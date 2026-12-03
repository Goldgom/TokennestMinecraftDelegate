package top.goldgom.aibotassist;

import com.google.gson.*;

/** Converts the bridge's conversation into the configured provider protocol. */
public final class ModelProtocol {
    public static final int MAX_OUTPUT_TOKENS = 65536;

    private ModelProtocol() {}
    public static void validate(String protocol,String group,boolean auto) {
        if (!("chat".equals(protocol)||"responses".equals(protocol)||auto&&"auto".equals(protocol)))
            throw new IllegalArgumentException("模型类型必须为 chat / responses"+(auto?" / auto":""));
        if(group==null||group.isBlank()||group.length()>64||group.chars().anyMatch(c->c<=32||c==127))
            throw new IllegalArgumentException("TokenNest渠道无效");
    }
    public static String path(String protocol){return "responses".equals(protocol)?"/responses":"/chat/completions";}
    public static JsonObject body(String protocol,String model,JsonArray messages,JsonArray tools) {
        JsonObject body=new JsonObject();body.addProperty("model",model);
        boolean responses="responses".equals(protocol);
        body.addProperty(responses?"max_output_tokens":"max_tokens",MAX_OUTPUT_TOKENS);
        if(!responses)body.add("messages",messages.deepCopy());
        else {
            body.addProperty("store",false);
            JsonArray input=new JsonArray();
            for(JsonElement entry:messages){
                JsonObject message=entry.getAsJsonObject();String role=message.get("role").getAsString();
                if(role.equals("tool")){
                    JsonObject output=new JsonObject();output.addProperty("type","function_call_output");
                    output.add("call_id",message.get("tool_call_id"));output.add("output",message.get("content"));input.add(output);continue;
                }
                JsonElement content=message.get("content");
                if(content!=null&&!content.isJsonNull()){
                    JsonObject converted=new JsonObject();converted.addProperty("role",role);
                    if(content.isJsonArray()){
                        JsonArray parts=new JsonArray();for(JsonElement part:content.getAsJsonArray()){
                            JsonObject p=part.getAsJsonObject(),next=new JsonObject();String type=p.get("type").getAsString();
                            if(type.equals("text")){next.addProperty("type",role.equals("assistant")?"output_text":"input_text");next.add("text",p.get("text"));}
                            else if(type.equals("image_url")){next.addProperty("type","input_image");next.add("image_url",p.getAsJsonObject("image_url").get("url"));if(p.getAsJsonObject("image_url").has("detail"))next.add("detail",p.getAsJsonObject("image_url").get("detail"));}
                            else throw new IllegalArgumentException("不支持的模型消息内容类型");
                            parts.add(next);
                        }converted.add("content",parts);
                    }else converted.add("content",content.deepCopy());
                    input.add(converted);
                }
                if(message.has("tool_calls"))for(JsonElement call:message.getAsJsonArray("tool_calls")){
                    JsonObject c=call.getAsJsonObject(),fn=c.getAsJsonObject("function"),next=new JsonObject();
                    next.addProperty("type","function_call");next.add("call_id",c.get("id"));next.add("name",fn.get("name"));next.add("arguments",fn.get("arguments"));input.add(next);
                }
            }body.add("input",input);
        }
        if(!tools.isEmpty()){
            JsonArray converted=new JsonArray();for(JsonElement entry:tools){
                if(!responses){converted.add(entry.deepCopy());continue;}
                JsonObject tool=entry.getAsJsonObject().getAsJsonObject("function").deepCopy();tool.addProperty("type","function");tool.addProperty("strict",false);converted.add(tool);
            }body.add("tools",converted);body.addProperty("tool_choice","auto");body.addProperty("parallel_tool_calls",false);
        }return body;
    }
    public static JsonObject message(String protocol,JsonObject reply){
        if(!"responses".equals(protocol))return normalizeChatMessage(reply);
        if(reply.has("error")&&!reply.get("error").isJsonNull() || reply.has("status")&&!"completed".equals(reply.get("status").getAsString()))
            throw new IllegalStateException("Responses生成未完成，请检查模型状态或输出限制");
        JsonArray output=reply.getAsJsonArray("output");if(output==null)throw new ResponseFailure("Responses响应缺少output");
        StringBuilder text=new StringBuilder();JsonArray calls=new JsonArray();
        for(JsonElement entry:output){JsonObject item=entry.getAsJsonObject();String type=item.get("type").getAsString();
            if(type.equals("message")&&item.has("content")&&item.get("content").isJsonArray())for(JsonElement part:item.getAsJsonArray("content")){
                JsonObject p=part.getAsJsonObject();String partType=p.has("type")?p.get("type").getAsString():"";
                if(("output_text".equals(partType)||"text".equals(partType))&&p.has("text")&&!p.get("text").isJsonNull())text.append(p.get("text").getAsString());
                else if("refusal".equals(partType)&&p.has("refusal")&&!p.get("refusal").isJsonNull())text.append(p.get("refusal").getAsString());
            }
            else if(type.equals("function_call")){
                JsonElement callId=item.has("call_id")&&!item.get("call_id").isJsonNull()?item.get("call_id"):item.get("id");
                String id=callId!=null&&callId.isJsonPrimitive()?callId.getAsString():"";
                String name=item.has("name")&&!item.get("name").isJsonNull()?item.get("name").getAsString():"";
                String rawArgs=item.has("arguments")&&!item.get("arguments").isJsonNull()?item.get("arguments").getAsString():"";
                calls.add(validatedToolCall(id,name,rawArgs));
            }
        }
        if(text.isEmpty()&&calls.isEmpty())throw new ResponseFailure("Responses未返回文本或工具调用");
        JsonObject message=new JsonObject();message.addProperty("role","assistant");message.addProperty("content",text.toString());if(!calls.isEmpty())message.add("tool_calls",calls);return message;
    }

    private static JsonObject normalizeChatMessage(JsonObject reply) {
        if(reply==null)throw new ResponseFailure("模型未返回响应对象");
        if(reply.has("error")&&!reply.get("error").isJsonNull())throw new ResponseFailure("模型服务返回错误，请检查配置或权限",false);
        JsonArray choices=reply.getAsJsonArray("choices");
        if(choices==null||choices.isEmpty()||!choices.get(0).isJsonObject())throw new ResponseFailure("模型响应缺少有效choices");
        JsonObject choice=choices.get(0).getAsJsonObject();
        String finishReason=choice.has("finish_reason")&&!choice.get("finish_reason").isJsonNull()&&choice.get("finish_reason").isJsonPrimitive()
            ?choice.get("finish_reason").getAsString():null;
        JsonObject raw=choice.getAsJsonObject("message");
        if(raw==null)throw new ResponseFailure("模型响应缺少message对象");
        StringBuilder text=new StringBuilder();
        if(raw.has("content")&&!raw.get("content").isJsonNull()){
            JsonElement content=raw.get("content");
            if(content.isJsonPrimitive())text.append(content.getAsString());
            else if(content.isJsonArray())for(JsonElement el:content.getAsJsonArray()){
                if(el.isJsonPrimitive())text.append(el.getAsString());
                else if(el.isJsonObject()){
                    JsonObject p=el.getAsJsonObject();
                    if(p.has("text")&&!p.get("text").isJsonNull())text.append(p.get("text").getAsString());
                }
            }
        }
        JsonArray calls=new JsonArray();
        if(raw.has("tool_calls")&&raw.get("tool_calls").isJsonArray()){
            for(JsonElement el:raw.getAsJsonArray("tool_calls")){
                if(!el.isJsonObject())throw new ResponseFailure("工具调用项格式无效");
                JsonObject c=el.getAsJsonObject();
                JsonObject fn=c.getAsJsonObject("function");
                if(fn==null)throw new ResponseFailure("工具调用缺少function字段");
                String id=c.has("id")&&!c.get("id").isJsonNull()?c.get("id").getAsString():"";
                String name=fn.has("name")&&!fn.get("name").isJsonNull()?fn.get("name").getAsString():"";
                String rawArgs=fn.has("arguments")&&!fn.get("arguments").isJsonNull()?fn.get("arguments").getAsString():"";
                calls.add(validatedToolCall(id,name,rawArgs));
            }
        }
        if(text.isEmpty()&&calls.isEmpty()){
            if("length".equalsIgnoreCase(finishReason)){
                throw new ThinkingLimitFailure("模型深度思考耗尽了单轮输出 token 上限"+usageHint(reply)+"，未留出生成工具调用或文本回复的空间；建议按子模块分阶段建造或调低思考强度。");
            }
            if(finishReason!=null&&!finishReason.isBlank()&&!"stop".equalsIgnoreCase(finishReason)){
                boolean retryable=!"content_filter".equalsIgnoreCase(finishReason)&&!"SAFETY".equalsIgnoreCase(finishReason);
                throw new ResponseFailure("模型未返回有效文本或工具调用（finish_reason="+sanitizeCode(finishReason)+"）",retryable);
            }
            throw new ResponseFailure("模型未返回有效文本或工具调用");
        }
        JsonObject clean=new JsonObject();
        clean.addProperty("role","assistant");
        if(!text.isEmpty()||calls.isEmpty())clean.addProperty("content",text.toString());
        else clean.add("content",JsonNull.INSTANCE);
        if(!calls.isEmpty())clean.add("tool_calls",calls);
        return clean;
    }

    private static JsonObject validatedToolCall(String id,String name,String rawArgs) {
        if(id==null||id.isBlank()||name==null||name.isBlank())throw new ResponseFailure("模型返回的工具调用缺少ID或名称");
        String normalized=rawArgs==null||rawArgs.isBlank()?"{}":rawArgs.trim();
        try{
            if(!JsonParser.parseString(normalized).isJsonObject())throw new ResponseFailure("模型工具参数必须为JSON对象");
        }catch(JsonSyntaxException bad){
            throw new ResponseFailure("模型工具参数JSON不完整或格式错误");
        }
        JsonObject c=new JsonObject(),fn=new JsonObject();
        c.addProperty("type","function");c.addProperty("id",id);
        fn.addProperty("name",name);fn.addProperty("arguments",normalized);
        c.add("function",fn);
        return c;
    }

    private static String sanitizeCode(String raw){
        if(raw==null)return "";
        String clean=raw.replaceAll("[^A-Za-z0-9_.-]","");
        return clean.substring(0,Math.min(48,clean.length()));
    }

    static String usageHint(JsonObject root){
        if(root==null||!root.has("usage")||!root.get("usage").isJsonObject())return "";
        JsonObject u=root.getAsJsonObject("usage");
        int comp=u.has("completion_tokens")&&u.get("completion_tokens").isJsonPrimitive()?u.get("completion_tokens").getAsInt():-1;
        int reas=-1;
        if(u.has("completion_tokens_details")&&u.get("completion_tokens_details").isJsonObject()){
            JsonObject d=u.getAsJsonObject("completion_tokens_details");
            if(d.has("reasoning_tokens")&&d.get("reasoning_tokens").isJsonPrimitive())reas=d.get("reasoning_tokens").getAsInt();
        }
        if(reas>0&&comp>0)return "（思考 "+reas+" / 输出上限 "+comp+" tokens）";
        if(comp>0)return "（completion_tokens="+comp+"）";
        return "";
    }

    public static class ResponseFailure extends IllegalArgumentException {
        private final boolean retryable;
        public ResponseFailure(String message){this(message,true);}
        public ResponseFailure(String message,boolean retryable){super(message);this.retryable=retryable;}
        public boolean retryable(){return retryable;}
    }

    /** Thrown when reasoning tokens consume 100% of max_tokens (finish_reason=length) before emitting text or tool calls. */
    public static final class ThinkingLimitFailure extends ResponseFailure {
        public ThinkingLimitFailure(String message){super(message,true);}
    }
}
