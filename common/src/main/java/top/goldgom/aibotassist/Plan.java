package top.goldgom.aibotassist;

import com.google.gson.*;
import java.util.*;

/** Untrusted model output; validated again on the authoritative server. */
public record Plan(String reply, List<Placement> blocks, List<String> commands, List<Removal> removals) {
    public Plan(String reply, List<Placement> blocks) { this(reply, blocks, List.of(), List.of()); }
    public Plan(String reply, List<Placement> blocks, List<String> commands) { this(reply, blocks, commands, List.of()); }
    public boolean hasActions() { return !blocks.isEmpty() || !commands.isEmpty() || !removals.isEmpty(); }
    public record Removal(int x, int y, int z) {}
    /** 0 means unlimited. The server still validates every target against world bounds, chunks, protection and materials. */
    public static final int DEFAULT_BLOCK_LIMIT = 0, RADIUS = 128;
    public static boolean validBlockId(String id) {
        return id != null && id.length()<=160 && id.matches("[a-z0-9_.-]+:[a-z0-9/._-]+");
    }
    public static boolean isAirBlockId(String id) {
        return "minecraft:air".equals(id) || "minecraft:cave_air".equals(id) || "minecraft:void_air".equals(id);
    }
    public record Placement(int x, int y, int z, String block, Map<String,String> properties, String nbt) {
        public Placement(int x,int y,int z,String block){this(x,y,z,block,Map.of(),"");}
        public Placement { properties=properties==null?Map.of():Map.copyOf(properties);nbt=nbt==null?"":nbt; }
    }
    public static void checkLimit(int limit,long count) {
        if(limit<0 || count<0)throw new IllegalArgumentException("方块限制必须为非负整数，0表示无限");
        if(limit>0 && count>limit)throw new IllegalArgumentException("放置和拆除超过设置的方块上限："+limit);
    }
    private record ParsedBlockSpec(String blockId, Map<String, String> properties) {}

    private static ParsedBlockSpec parseBlockSpec(JsonObject entry) {
        String raw = entry.get("block").getAsString().trim();
        Map<String, String> props = new LinkedHashMap<>();
        int open = raw.indexOf('[');
        if (open >= 0) {
            if (!raw.endsWith("]") || raw.indexOf('[', open + 1) >= 0) {
                throw new IllegalArgumentException("方块内联状态语法无效：" + raw);
            }
            String inside = raw.substring(open + 1, raw.length() - 1).trim();
            raw = raw.substring(0, open).trim();
            parseStatePairs(inside, props);
        }
        if (raw.matches("[a-z0-9/._-]{1,128}")) {
            raw = "minecraft:" + raw;
        }
        if (!validBlockId(raw)) throw new IllegalArgumentException("方块ID格式无效：" + raw);
        if (entry.has("state") && !entry.get("state").isJsonNull()) {
            parseStatePairs(entry.get("state").getAsString(), props);
        }
        if (entry.has("properties") && !entry.get("properties").isJsonNull()) {
            for (var kv : entry.getAsJsonObject("properties").entrySet()) {
                putValidatedProp(props, kv.getKey(), kv.getValue().getAsString());
            }
        }
        return new ParsedBlockSpec(raw, props);
    }

    private static void parseStatePairs(String stateText, Map<String, String> target) {
        String trimmed = stateText == null ? "" : stateText.trim();
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        if (trimmed.isEmpty()) return;
        for (String pair : trimmed.split(",")) {
            String p = pair.trim();
            if (p.isEmpty()) continue;
            int eq = p.indexOf('=');
            if (eq <= 0 || eq == p.length() - 1) throw new IllegalArgumentException("方块状态键值对无效：" + p);
            putValidatedProp(target, p.substring(0, eq).trim(), p.substring(eq + 1).trim());
        }
    }

    private static void putValidatedProp(Map<String, String> target, String key, String value) {
        if (target.size() >= 32 && !target.containsKey(key)) throw new IllegalArgumentException("方块状态属性过多");
        if (!key.matches("[a-z0-9_]{1,64}") || !value.matches("[a-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("方块状态无效：" + key + "=" + value);
        }
        target.put(key, value);
    }

    public static Plan parse(String text) {return parse(text,DEFAULT_BLOCK_LIMIT);}
    public static Plan parse(String text,int limit) {
        checkLimit(limit,0);
        if (text == null || text.length() > PacketChunks.MAX_BYTES) throw new IllegalArgumentException("方案过长");
        JsonObject o = JsonParser.parseString(text).getAsJsonObject();
        String reply = o.has("reply") && !o.get("reply").isJsonNull() ? o.get("reply").getAsString() : "";
        if (reply.length() > 4000) throw new IllegalArgumentException("回复过长");
        if (!o.has("blocks") && !o.has("volumes")) throw new IllegalArgumentException("方案至少需要blocks或volumes数组");
        JsonArray a = o.getAsJsonArray("blocks");
        if(a==null)a=new JsonArray();
        checkLimit(limit,a.size());
        Map<String,Removal> airRemovals=new LinkedHashMap<>();
        Map<String,Placement> expanded=volumes(o,limit,airRemovals);
        List<Placement> result = new ArrayList<>();
        Set<String> seenExplicit = new HashSet<>();
        for (JsonElement e : a) {
            JsonObject b = e.getAsJsonObject();
            int x = integer(b, "x"), y = integer(b, "y"), z = integer(b, "z");
            if (Math.abs((long)x) > RADIUS || Math.abs((long)y) > RADIUS || Math.abs((long)z) > RADIUS)
                throw new IllegalArgumentException("超出建造半径");
            ParsedBlockSpec spec = parseBlockSpec(b);
            String key = x + "," + y + "," + z;
            if (!seenExplicit.add(key)) throw new IllegalArgumentException("重复坐标");
            String nbt=b.has("nbt")&&!b.get("nbt").isJsonNull()?b.get("nbt").getAsString():"";
            if(nbt.length()>8192)throw new IllegalArgumentException("方块NBT过长");
            if (isAirBlockId(spec.blockId())) {
                expanded.remove(key);
                airRemovals.put(key, new Removal(x, y, z));
                checkLimit(limit, (long)expanded.size() + airRemovals.size());
            } else {
                airRemovals.remove(key);
                expanded.put(key, new Placement(x,y,z,spec.blockId(),spec.properties(),nbt));
                checkLimit(limit, (long)expanded.size() + airRemovals.size());
            }
        }
        result.addAll(expanded.values());
        Set<String> occupiedByPlacements = new HashSet<>(expanded.keySet());
        List<String> commands = new ArrayList<>();
        if (o.has("commands")) {
            JsonArray c = o.getAsJsonArray("commands");
            if (c.size() > CommandPolicy.MAX_COMMANDS) throw new IllegalArgumentException("命令数量超限");
            for (JsonElement e : c) commands.add(CommandPolicy.normalize(e.getAsString()));
        }
        Map<String, Removal> mergedRemovals = new LinkedHashMap<>(airRemovals);
        if (o.has("removals")) {
            JsonArray removalsJson = o.getAsJsonArray("removals");
            Set<String> seenRemovals = new HashSet<>();
            for (JsonElement e : removalsJson) {
                JsonObject b = e.getAsJsonObject();
                int x = integer(b, "x"), y = integer(b, "y"), z = integer(b, "z");
                if (Math.abs((long)x) > RADIUS || Math.abs((long)y) > RADIUS || Math.abs((long)z) > RADIUS)
                    throw new IllegalArgumentException("拆除超出半径");
                String key = x + "," + y + "," + z;
                if (occupiedByPlacements.contains(key) || !seenRemovals.add(key))
                    throw new IllegalArgumentException("放置/拆除坐标重复");
                mergedRemovals.put(key, new Removal(x, y, z));
            }
        }
        checkLimit(limit, (long)mergedRemovals.size() + result.size());
        return new Plan(reply, List.copyOf(result), List.copyOf(commands), List.copyOf(mergedRemovals.values()));
    }
    /** Compact box/ellipsoid primitives let the model describe large 3D volumes without listing every voxel. */
    private static Map<String,Placement> volumes(JsonObject plan,int limit,Map<String,Removal> airRemovals) {
        Map<String,Placement> result=new LinkedHashMap<>();
        if(!plan.has("volumes"))return result;
        JsonArray volumes=plan.getAsJsonArray("volumes");
        if(volumes.size()>64)throw new IllegalArgumentException("单个方案最多64个体积，请分批提交");
        for(var element:volumes) {
            JsonObject volume=element.getAsJsonObject();String kind=volume.get("kind").getAsString();
            if(!Set.of("box","ellipsoid").contains(kind))throw new IllegalArgumentException("无效体积类型："+kind);
            ParsedBlockSpec spec = parseBlockSpec(volume);
            boolean isAir = isAirBlockId(spec.blockId());
            JsonObject from=volume.getAsJsonObject("from"),to=volume.getAsJsonObject("to");
            int x1=integer(from,"x"),y1=integer(from,"y"),z1=integer(from,"z"),x2=integer(to,"x"),y2=integer(to,"y"),z2=integer(to,"z");
            for(int value:new int[]{x1,y1,z1,x2,y2,z2})if(Math.abs((long)value)>RADIUS)throw new IllegalArgumentException("体积超出建造半径");
            if(x1>x2||y1>y2||z1>z2)throw new IllegalArgumentException("from坐标必须小于等于to");
            for(int y=y1;y<=y2;y++)for(int x=x1;x<=x2;x++)for(int z=z1;z<=z2;z++) {
                double dx=(2.0*x-x1-x2)/(x2-x1+1),dy=(2.0*y-y1-y2)/(y2-y1+1),dz=(2.0*z-z1-z2)/(z2-z1+1);
                if(kind.equals("ellipsoid")&&dx*dx+dy*dy+dz*dz>1)continue;
                String key = x+","+y+","+z;
                if (isAir) {
                    result.remove(key);
                    airRemovals.put(key, new Removal(x, y, z));
                } else {
                    airRemovals.remove(key);
                    result.put(key, new Placement(x,y,z,spec.blockId(),spec.properties(),""));
                }
                checkLimit(limit,(long)result.size()+airRemovals.size());
            }
        }
        return result;
    }
    private static int integer(JsonObject o, String key) {
        try{return o.get(key).getAsBigDecimal().intValueExact();}catch(ArithmeticException e){throw new IllegalArgumentException("坐标必须为有效整数",e);}
    }
    public Map<String, Integer> materials() {
        Map<String, Integer> m = new TreeMap<>();
        blocks.forEach(b -> m.merge(b.block, 1, Integer::sum));
        return m;
    }
}
