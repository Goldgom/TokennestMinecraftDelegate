package top.goldgom.aibotassist.client;

import java.util.*;
import java.util.function.Function;

/** One selected crafting route; sibling branches draw from the same batch surplus. */
public final class CraftTree {
    public record Route(String id, long yield, Map<String,Long> inputs, Map<String,Long> returns, String process) {}
    public record Line(int depth, String item, long amount, long batches, String detail) {}
    public record Result(List<Line> lines, Map<String,Long> materials, Map<String,Long> missing, Set<String> processes) {}

    public static Result calculate(String target, int count, Map<String,Long> inventory, Function<String,List<Route>> recipes, String preferred) {
        if (count < 1 || count > 65536) throw new IllegalArgumentException("count");
        return calculate(target,count,inventory,recipes,preferred,id->false);
    }
    public static Result calculate(String target,int count,Map<String,Long> inventory,Function<String,List<Route>> recipes,
                                   String preferred,java.util.function.Predicate<String> gathered) {
        if (count < 1 || count > 65536) throw new IllegalArgumentException("count");
        var gross = new Pass(recipes, Map.of(),gathered);
        var net = new Pass(recipes, inventory,gathered);
        gross.expand(target, count, 0, preferred);
        net.expand(target, count, 0, preferred);
        return new Result(List.copyOf(gross.lines), gross.leaves, net.leaves, gross.processes);
    }

    private static final class Pass {
        final Function<String,List<Route>> recipes;
        final Map<String,Long> available;
        final Set<String> path = new LinkedHashSet<>(), processes = new LinkedHashSet<>();
        final List<Line> lines = new ArrayList<>();
        final Map<String,Long> leaves = new LinkedHashMap<>();
        final java.util.function.Predicate<String> gathered;
        Pass(Function<String,List<Route>> recipes, Map<String,Long> initial,java.util.function.Predicate<String> gathered) {
            this.gathered=gathered;
            this.recipes = recipes;
            available = new HashMap<>(initial);
        }
        void expand(String item, long amount, int depth, String preferred) {
            if (lines.size() >= 1024 || depth > 16) throw new IllegalArgumentException("limit");
            long used = Math.min(available.getOrDefault(item,0L), amount);
            if (used > 0) available.merge(item,-used,Long::sum);
            long needed = amount - used;
            if (needed == 0) { lines.add(new Line(depth,item,amount,0,"stock")); return; }
            List<Route> choices = depth>0 && gathered.test(item) ? List.of() : recipes.apply(item);
            path.add(item);
            Route route = null;
            for (Route r : choices) {
                if (depth == 0 && !preferred.isEmpty() && !r.id.equals(preferred)) continue;
                if (r.yield <= 0 || r.inputs.isEmpty() || !Collections.disjoint(r.inputs.keySet(),path)) continue;
                route = r;
                break;
            }
            if (route == null) {
                lines.add(new Line(depth,item,needed,0,choices.isEmpty() ? "source" : "boundary"));
                leaves.merge(item,needed,Math::addExact);
            } else {
                long batches = 1 + (needed - 1) / route.yield;
                lines.add(new Line(depth,item,amount,batches,route.id));
                processes.add(route.process);
                for (var entry : route.inputs.entrySet()) {
                    long perBatch = entry.getValue();
                    if (perBatch <= 0) throw new IllegalArgumentException("ingredient");
                    // A reusable mould is required for the first batch and returns after each use.
                    long reusable = Math.min(perBatch, route.returns.getOrDefault(entry.getKey(),0L));
                    long required = Math.addExact(perBatch,Math.multiplyExact(batches - 1,perBatch - reusable));
                    expand(entry.getKey(),required,depth+1,"");
                }
                for (var entry : route.returns.entrySet()) {
                    long returned = Math.multiplyExact(batches,entry.getValue());
                    long reused = Math.multiplyExact(batches-1, Math.min(entry.getValue(),route.inputs.getOrDefault(entry.getKey(),0L)));
                    available.merge(entry.getKey(),returned-reused,Math::addExact);
                }
                available.merge(item,Math.multiplyExact(batches,route.yield)-needed,Math::addExact);
            }
            path.remove(item);
        }
    }
    private CraftTree() {}
}
