package top.goldgom.aibotassist.client;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import top.goldgom.aibotassist.ModelRatings;
import top.goldgom.aibotassist.WorkstationRules;

final class PlanningAgents {
    interface Catalog { List<String> models() throws Exception; }
    interface Runner { JsonObject run(String model,String task) throws Exception; }
    record Task(String model,String text) {}
    static JsonObject execute(String parent,JsonObject args,Catalog catalog,Runner runner,BooleanSupplier stopped) throws Exception {
        if (args.has("list_models") && (!args.get("list_models").isJsonPrimitive()
            || !args.getAsJsonPrimitive("list_models").isBoolean())) throw new IllegalArgumentException("list_models 必须是布尔值");
        boolean list=args.has("list_models") && args.get("list_models").getAsBoolean();
        boolean batch=args.has("tasks");
        if ((list?1:0)+(batch?1:0)+(args.has("task")?1:0)!=1)
            throw new IllegalArgumentException("请选择查询候选模型、一项任务或一批并行任务");
        List<JsonObject> inputs=new ArrayList<>();
        if (batch) {
            if (!args.get("tasks").isJsonArray() || args.has("model")) throw new IllegalArgumentException("请为各子任务单独指定模型");
            var tasks=args.getAsJsonArray("tasks");
            if (tasks.isEmpty() || tasks.size()>ModelRatings.MAX_CHILDREN) throw new IllegalArgumentException("每批可分配 1～4 项任务");
            for (var task:tasks) {
                if (!task.isJsonObject()) throw new IllegalArgumentException("子任务格式无效");
                inputs.add(task.getAsJsonObject());
            }
        } else if (!list) inputs.add(args);
        for (var input : inputs) {
            if (input.has("model") && (!input.get("model").isJsonPrimitive() || !input.getAsJsonPrimitive("model").isString()))
                throw new IllegalArgumentException("子模型 ID 必须是文字");
        }
        Set<String> available=new LinkedHashSet<>();
        available.add(parent);
        if (list || inputs.stream().anyMatch(i -> i.has("model") && !parent.equals(i.get("model").getAsString()))) {
            for (String id:catalog.models()) if (ModelRatings.permits(parent,id)) available.add(id);
        }
        if (list) {
            var result=new JsonObject();
            result.addProperty("parent",parent);
            result.addProperty("source","Arena Text (style control), overall, 2026-11-22");
            var models=new JsonArray();
            for (var id:available) {
                var item=new JsonObject(); item.addProperty("model",id);
                var rating=ModelRatings.lookup(id);
                if (rating!=null) { item.addProperty("rating_low",rating.low());item.addProperty("rating_high",rating.high()); }
                item.addProperty("compute",WorkstationRules.modelLoad(id)); models.add(item);
            }
            result.add("models",models);return result;
        }
        List<Task> tasks=new ArrayList<>();
        for (var input:inputs) {
            if (!input.has("task") || !input.get("task").isJsonPrimitive() || !input.getAsJsonPrimitive("task").isString())
                throw new IllegalArgumentException("子任务需要文本说明");
            String task=input.get("task").getAsString().strip();
            if (task.isEmpty() || task.length()>2000) throw new IllegalArgumentException("子任务限 1～2000 字");
            String id=input.has("model")?input.get("model").getAsString():parent;
            if (id.equals("auto")) id=available.stream().min(Comparator.<String>comparingInt(WorkstationRules::modelLoad)
                .thenComparing(Comparator.comparingDouble((String m)->ModelRatings.lookup(m)==null?0:ModelRatings.lookup(m).low()).reversed())
                .thenComparing(Comparator.naturalOrder())).orElse(parent);
            if (!available.contains(id) || !ModelRatings.permits(parent,id)) throw new IllegalArgumentException("子模型不可用或高于主模型："+id);
            tasks.add(new Task(id,task));
        }
        try (var workers=Executors.newVirtualThreadPerTaskExecutor()) {
            var futures=new ArrayList<Future<JsonObject>>();
            try {
                for (var task:tasks) futures.add(workers.submit(()->{
                    if (stopped.getAsBoolean()) throw new InterruptedException();
                    var result=new JsonObject();result.addProperty("model",task.model);
                    try {
                        var answer=runner.run(task.model,task.text);
                        result.addProperty("status","completed");
                        result.addProperty("role","assistant");
                        var content=answer.get("content");
                        if(content==null || !content.isJsonPrimitive() || content.getAsString().isBlank())
                            throw new IllegalArgumentException("子代理未返回文字建议");
                        result.add("content",content);
                    } catch (InterruptedException ex) { throw ex; }
                    catch(Exception ex) {
                        result.addProperty("status","rejected");
                        result.addProperty("reason",ex instanceof IllegalArgumentException || ex instanceof ClientServerApi.Failure
                            ? ex.getMessage() : PiDiagnostics.explain(ex));
                    }
                    return result;
                }));
                var results=new JsonArray();
                for (var f:futures) {
                    while (!stopped.getAsBoolean()) {
                        try { results.add(f.get(200,TimeUnit.MILLISECONDS)); break; }
                        catch (TimeoutException ignored) { /* Observe cancellation even while an upstream is silent. */ }
                    }
                    if (stopped.getAsBoolean()) throw new InterruptedException();
                }
                if (!batch) return results.get(0).getAsJsonObject();
                var out=new JsonObject();out.add("results",results);return out;
            } finally { for (var f:futures) f.cancel(true); }
        }
    }
    private PlanningAgents() {}
}
