package top.goldgom.aibotassist;

import com.google.gson.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Shared tick timetable. One lane visits one worksite in each wave, including paired doors and beds. */
public record DroneFlight(UUID id, Vec3 home, long start, int drones, List<Wave> waves, int returnTicks) {
    public record Wave(List<BlockPos> sites, int arrival, int finish) {}
    public record Pose(Vec3 position, Vec3 beam) {}
    public static final int MAX_DRONES = 12;
    // Show the craft at its hatch before departure, including across an ordinary packet delay.
    static final int LAUNCH_DELAY = 6;

    static DroneFlight plan(Vec3 home, long start, List<List<BlockPos>> stops, List<Integer> work, boolean strict) {
        int count = stops.stream().mapToInt(List::size).max().orElseThrow();
        if (count < 1 || count > MAX_DRONES || work.size() != stops.size()) throw new IllegalArgumentException("Invalid drone flight");
        var positions = new Vec3[count];
        Arrays.fill(positions, home);
        var waves = new ArrayList<Wave>();
        int elapsed = 0;
        for (int i=0; i<stops.size(); i++) {
            var sites = stops.get(i);
            double farthest = 0;
            for (int lane=0; lane<sites.size(); lane++) {
                Vec3 next = hover(sites.get(lane));
                farthest = Math.max(farthest, positions[lane].distanceTo(next));
                positions[lane] = next;
            }
            int arrival = elapsed + DroneEffects.flightTicks(farthest, strict, count);
            elapsed = arrival + Math.max(4, work.get(i));
            waves.add(new Wave(List.copyOf(sites), arrival, elapsed));
        }
        double distance = Arrays.stream(positions).mapToDouble(home::distanceTo).max().orElse(0);
        return new DroneFlight(UUID.randomUUID(), home, start, count, List.copyOf(waves),
            Math.max(6, DroneEffects.flightTicks(distance, strict, count)*3/4));
    }

    public long end() { return start + waves.getLast().finish + returnTicks; }
    public long placementTick(int wave) {
        var visit = waves.get(wave);
        return start + visit.arrival + (visit.finish - visit.arrival) / 2;
    }

    private static Vec3 hover(BlockPos block) { return Vec3.atCenterOf(block).add(0, 0.8, 0); }

    public Pose pose(int lane, double age) {
        Vec3 from = home;
        int departed = 0;
        for (var wave : waves) {
            boolean working = lane < wave.sites.size();
            Vec3 to = working ? hover(wave.sites.get(lane)) : from;
            if (age < wave.arrival) return new Pose(arc(from,to,(age-departed)/(wave.arrival-departed),lane),null);
            if (age < wave.finish) {
                double phase = Math.PI*(age-wave.arrival)/(wave.finish-wave.arrival);
                Vec3 orbit = working ? to.add(Math.sin(age*0.45+lane)*0.18*Math.sin(phase), 0.07*Math.sin(phase), 0) : to;
                return new Pose(orbit, working ? Vec3.atCenterOf(wave.sites.get(lane)) : null);
            }
            from = to;
            departed = wave.finish;
        }
        return new Pose(arc(from,home,(age-departed)/returnTicks,lane),null);
    }

    private static Vec3 arc(Vec3 from, Vec3 to, double fraction, int lane) {
        if (from.equals(to)) return from;
        double t = Math.clamp(fraction,0,1);
        double arch = Math.sin(t*Math.PI);
        return from.lerp(to,t*t*(3-2*t)).add(Math.cos(lane)*0.2*arch,
            Math.clamp(from.distanceTo(to)*0.12,0.4,5)*arch,Math.sin(lane)*0.2*arch);
    }

    public JsonObject packet(String dimension) {
        var out = new JsonObject();
        out.addProperty("action","drone_swarm");
        out.addProperty("id",id.toString());
        out.addProperty("dimension",dimension);
        out.addProperty("sx",home.x); out.addProperty("sy",home.y); out.addProperty("sz",home.z);
        out.addProperty("start",start); out.addProperty("drones",drones); out.addProperty("return_ticks",returnTicks);
        var path = new JsonArray();
        for (var wave : waves) {
            var leg = new JsonObject();
            leg.addProperty("arrival",wave.arrival); leg.addProperty("finish",wave.finish);
            var sites = new JsonArray();
            for (var site : wave.sites) sites.add(site.asLong());
            leg.add("sites",sites); path.add(leg);
        }
        out.add("waves",path);
        return out;
    }

    public static DroneFlight read(JsonObject packet) {
        int count=packet.get("drones").getAsInt();
        if (count<1 || count>MAX_DRONES) throw new IllegalArgumentException("Invalid drone count");
        var waves=new ArrayList<Wave>();
        int last=0;
        for(var el : packet.getAsJsonArray("waves")) {
            var leg=el.getAsJsonObject();
            var stops=new ArrayList<BlockPos>();
            for(var pos : leg.getAsJsonArray("sites")) stops.add(BlockPos.of(pos.getAsLong()));
            int arrival=leg.get("arrival").getAsInt(), finish=leg.get("finish").getAsInt();
            if(stops.isEmpty() || stops.size()>count || arrival<=last || finish<=arrival) throw new IllegalArgumentException("Invalid drone route");
            waves.add(new Wave(List.copyOf(stops),arrival,finish)); last=finish;
        }
        int ret=packet.get("return_ticks").getAsInt();
        if(waves.isEmpty() || ret<1) throw new IllegalArgumentException("Incomplete drone flight");
        return new DroneFlight(UUID.fromString(packet.get("id").getAsString()),
            new Vec3(packet.get("sx").getAsDouble(),packet.get("sy").getAsDouble(),packet.get("sz").getAsDouble()),
            packet.get("start").getAsLong(),count,List.copyOf(waves),ret);
    }
}
