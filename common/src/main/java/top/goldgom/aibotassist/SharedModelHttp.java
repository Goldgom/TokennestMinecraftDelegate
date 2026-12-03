package top.goldgom.aibotassist;

import com.google.gson.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.*;

/** Fixed-provider requests with bounded retries; clients cannot select the URL, model or headers. */
public final class SharedModelHttp {
    private static final HttpClient CLIENT=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NEVER).build();
    private static final int MODEL_REQUEST_TIMEOUT_SECONDS=3600;
    private SharedModelHttp(){}
    public static JsonObject body(ServerApiConfig config,JsonObject input){
        return body(config,input,config.model);
    }
    private static JsonObject body(ServerApiConfig config, JsonObject input,String selectedModel){
        JsonArray messages=input.getAsJsonArray("messages");if(messages==null||messages.isEmpty()||messages.size()>256)throw new IllegalArgumentException("消息数量无效");
        JsonArray tools=input.has("tools")?input.getAsJsonArray("tools"):new JsonArray();if(tools.size()>64)throw new IllegalArgumentException("工具数量过多");
        JsonObject body=ModelProtocol.body(config.modelProtocol,selectedModel,messages,tools);
        if(body.toString().getBytes(StandardCharsets.UTF_8).length>PacketChunks.MAX_BYTES)throw new IllegalArgumentException("模型请求超过8MiB");return body;
    }
    public static CompletableFuture<JsonObject> request(ServerApiConfig config,JsonObject input){
        return request(CLIENT,config,input);
    }
    static CompletableFuture<JsonObject> request(HttpClient client,ServerApiConfig config,JsonObject input){
        return request(client,config,input,config.model);
    }
    static CompletableFuture<JsonObject> childRequest(ServerApiConfig config,JsonObject input,String selectedModel) {
        if (!config.eligibleModels().contains(selectedModel)) throw new IllegalArgumentException("该子模型未获服务器授权");
        if (input.has("tools") && !input.getAsJsonArray("tools").isEmpty()) throw new IllegalArgumentException("规划子代理不能执行游戏工具");
        return request(CLIENT,config,input,selectedModel);
    }
    private static CompletableFuture<JsonObject> request(HttpClient client,ServerApiConfig config,JsonObject input,String selectedModel){
        var request=HttpRequest.newBuilder(java.net.URI.create(ServerApiConfig.endpoint(config.baseUrl)+ModelProtocol.path(config.modelProtocol))).timeout(Duration.ofSeconds(MODEL_REQUEST_TIMEOUT_SECONDS))
            .header("Authorization","Bearer "+config.apiKey).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body(config,input,selectedModel).toString())).build();
        if(ServerApiConfig.endpoint(config.baseUrl).toString().equals("https://openai.goldgom.top/v1"))request=HttpRequest.newBuilder(request, (name,value)->true).header("X-TokenNest-Group",config.group).build();
        var result=new CompletableFuture<JsonObject>();
        var streamRef=new java.util.concurrent.atomic.AtomicReference<java.io.InputStream>();
        var flight=new java.util.concurrent.atomic.AtomicReference<CompletableFuture<?>>();
        var aborted=new java.util.concurrent.atomic.AtomicBoolean();
        attempt(client,config,request,result,streamRef,flight,aborted,1);
        result.whenComplete((v,e)->{if(e!=null){aborted.set(true);var current=flight.get();if(current!=null)current.cancel(true);var stream=streamRef.get();if(stream!=null)try{stream.close();}catch(Exception ignored){}}});
        return result;
    }

    private static void attempt(HttpClient client,ServerApiConfig config,HttpRequest request,CompletableFuture<JsonObject> result,
                                java.util.concurrent.atomic.AtomicReference<java.io.InputStream> streamRef,
                                java.util.concurrent.atomic.AtomicReference<CompletableFuture<?>> flight,
                                java.util.concurrent.atomic.AtomicBoolean aborted,int attempt) {
        if(aborted.get()||result.isDone())return;
        CompletableFuture<HttpResponse<java.io.InputStream>> upstream=client.sendAsync(request,HttpResponse.BodyHandlers.ofInputStream());
        flight.set(upstream);
        upstream.thenApplyAsync(response->decode(config,response,streamRef,aborted)).whenComplete((value,error)->{
            if(error==null){result.complete(value);return;}
            Throwable cause=unwrap(error);
            long retryAfterMs = cause instanceof Failure f ? f.retryAfterMs : 0;
            long delay = ModelRetry.delayAfter(attempt, retryAfterMs);
            if (!aborted.get() && delay != ModelRetry.STOP && retryable(cause)) {
                CompletableFuture.delayedExecutor(delay,TimeUnit.MILLISECONDS).execute(()->attempt(client,config,request,result,streamRef,flight,aborted,attempt+1));
            } else result.completeExceptionally(cause);
        });
    }

    private static JsonObject decode(ServerApiConfig config,HttpResponse<java.io.InputStream> response,
                                     java.util.concurrent.atomic.AtomicReference<java.io.InputStream> streamRef,
                                     java.util.concurrent.atomic.AtomicBoolean aborted) {
        try(var stream=response.body()) {
            streamRef.set(stream);if(aborted.get())throw new Failure("共享API请求已取消");
            if(response.statusCode()<200||response.statusCode()>=300){
                long retryAfter=ModelRetry.retryAfterMs(response.headers());
                throw new Failure("共享API返回HTTP"+response.statusCode()+"，请联系管理员检查认证、模型或额度",response.statusCode(),retryAfter);
            }
            byte[] bytes=stream.readNBytes(PacketChunks.MAX_BYTES+1);if(bytes.length>PacketChunks.MAX_BYTES)throw new Failure("共享API响应超过传输上限");
            String contentType=response.headers().firstValue("Content-Type").orElse("");
            JsonObject raw=ModelResponseReader.parse(new String(bytes,StandardCharsets.UTF_8),contentType);
            JsonObject message=ModelProtocol.message(config.modelProtocol,raw);
            if(message==null)throw new Failure("共享API未返回有效消息");
            JsonObject clean=new JsonObject();clean.addProperty("role","assistant");for(String key:new String[]{"content","tool_calls"})if(message.has(key))clean.add(key,message.get(key));return clean;
        }catch(Failure e){throw e;}catch(ModelProtocol.ResponseFailure rf){throw new Failure("共享API响应不完整，正在检查或重试",rf,rf.retryable());}catch(Exception e){throw new Failure("共享API网络或响应错误，请联系管理员检查",e);}
    }

    private static boolean retryable(Throwable failure) {
        for(Throwable cause=failure;cause!=null;cause=cause.getCause()) {
            if(cause instanceof Failure f) {
                if(f.status>=0)return ModelRetry.isTransientStatus(f.status);
                if(f.explicitRetryable!=null)return f.explicitRetryable;
                continue;
            }
            if(cause instanceof ModelProtocol.ResponseFailure rf)return rf.retryable();
            if(cause instanceof javax.net.ssl.SSLHandshakeException || cause instanceof javax.net.ssl.SSLPeerUnverifiedException)return false;
            if(cause instanceof java.io.IOException || cause instanceof com.google.gson.JsonParseException || cause instanceof IllegalStateException)return true;
        }
        return false;
    }

    private static Throwable unwrap(Throwable failure) {
        while((failure instanceof CompletionException||failure instanceof ExecutionException)&&failure.getCause()!=null)failure=failure.getCause();
        return failure;
    }

    public static final class Failure extends RuntimeException{
        private final int status;
        private final long retryAfterMs;
        private final Boolean explicitRetryable;
        public Failure(String text){this(text,-1,0L);}
        public Failure(String text,int status){this(text,status,0L);}
        public Failure(String text,int status,long retryAfterMs){super(text);this.status=status;this.retryAfterMs=retryAfterMs;this.explicitRetryable=null;}
        public Failure(String text,Throwable cause){super(text,cause);status=-1;retryAfterMs=0L;explicitRetryable=null;}
        public Failure(String text,Throwable cause,boolean retryable){super(text,cause);status=-1;retryAfterMs=0L;explicitRetryable=retryable;}
    }
}
