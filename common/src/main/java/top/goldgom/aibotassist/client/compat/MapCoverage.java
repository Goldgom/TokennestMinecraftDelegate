package top.goldgom.aibotassist.client.compat;

import com.google.gson.*;
import java.util.*;
import static top.goldgom.aibotassist.client.MapCardImages.SIZE;

/** World-space bounds of a north-up terrain snapshot. Marks keep exact block coordinates at every scale. */
record MapCoverage(int x,int z,int step,List<Label> annotations) {
    record Label(int x,int z,String name) {}
    static MapCoverage forRequest(JsonObject args,int playerX,int playerZ) {
        List<Label> labels=new ArrayList<>();
        if(args.has("annotations")){
            if(!args.get("annotations").isJsonArray() || args.getAsJsonArray("annotations").size()>8)
                throw new IllegalArgumentException("annotations must contain at most eight positions");
            for(var element:args.getAsJsonArray("annotations")){
                if(!element.isJsonObject())throw new IllegalArgumentException("annotation requires x, z and label");
                var mark=element.getAsJsonObject();
                if(!mark.has("label") || !mark.get("label").isJsonPrimitive() || !mark.getAsJsonPrimitive("label").isString())
                    throw new IllegalArgumentException("annotation label required");
                String name=mark.get("label").getAsString().strip();
                if(name.isEmpty() || name.length()>32 || name.chars().anyMatch(Character::isISOControl))
                    throw new IllegalArgumentException("annotation label must be 1..32 characters");
                labels.add(new Label(coordinate(mark,"x"),coordinate(mark,"z"),name.replace('`','\'')));
            }
        }
        int minX=playerX,maxX=playerX,minZ=playerZ,maxZ=playerZ;
        for(var p:labels){minX=Math.min(minX,p.x);maxX=Math.max(maxX,p.x);minZ=Math.min(minZ,p.z);maxZ=Math.max(maxZ,p.z);}
        int step=args.has("step")?number(args,"step"):1;
        if(step<1 || step>32)throw new IllegalArgumentException("step must be 1..32");
        // For a distant destination, show its neighbourhood instead of an empty continent-wide map.
        if(maxX-minX>=SIZE*step || maxZ-minZ>=SIZE*step) {
            minX=labels.stream().mapToInt(Label::x).min().orElse(playerX);
            maxX=labels.stream().mapToInt(Label::x).max().orElse(playerX);
            minZ=labels.stream().mapToInt(Label::z).min().orElse(playerZ);
            maxZ=labels.stream().mapToInt(Label::z).max().orElse(playerZ);
        }
        int cx=args.has("x")?coordinate(args,"x"):Math.floorDiv(minX+maxX+1,2);
        int cz=args.has("z")?coordinate(args,"z"):Math.floorDiv(minZ+maxZ+1,2);
        for(var p:labels){
            int required=Math.max(Math.max(cx-p.x,p.x-cx+1),Math.max(cz-p.z,p.z-cz+1));
            int needed=Math.ceilDiv(required,SIZE/2);
            if(needed>32 || args.has("step") && needed>step)
                throw new IllegalArgumentException("annotation outside this map; change center/step or split the map");
            step=Math.max(step,needed);
        }
        return new MapCoverage(cx,cz,step,List.copyOf(labels));
    }
    private static int coordinate(JsonObject args,String key){
        int n=number(args,key);
        if(n< -30_000_000 || n>30_000_000)throw new IllegalArgumentException("invalid coordinate "+key);
        return n;
    }
    private static int number(JsonObject args,String key){
        var value=args.get(key);
        if(value==null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())throw new IllegalArgumentException("integer required: "+key);
        try{return value.getAsBigDecimal().intValueExact();}
        catch(ArithmeticException e){throw new IllegalArgumentException("invalid integer: "+key);}
    }
}
