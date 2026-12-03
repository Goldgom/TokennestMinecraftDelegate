package top.goldgom.aibotassist;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class AgentArgumentsTest {
 @Test void missingDimensionsReturnsActionableError(){JsonObject a=JsonParser.parseString("{\"token\":\"t\",\"kind\":\"house\"}").getAsJsonObject();var e=assertThrows(IllegalArgumentException.class,()->AgentToolCatalog.validateArgs("build_structure",a));assertTrue(e.getMessage().contains("width"));}
 @Test void paletteWithoutMaterialHasExplicitFallback(){JsonObject a=JsonParser.parseString("{\"token\":\"t\",\"kind\":\"house\",\"width\":5,\"depth\":5,\"height\":4,\"palette\":{\"wall\":\"minecraft:birch_planks\",\"roof\":\"minecraft:stone_bricks\"}}").getAsJsonObject();assertDoesNotThrow(()->AgentToolCatalog.validateArgs("build_structure",a));assertEquals("minecraft:birch_planks",AgentToolCatalog.fallbackMaterial(a));}
 @Test void emptyMaterialsAndFractionalDimensionsRejected(){JsonObject a=JsonParser.parseString("{\"token\":\"t\",\"kind\":\"house\",\"width\":5,\"depth\":5,\"height\":4}").getAsJsonObject();assertThrows(IllegalArgumentException.class,()->AgentToolCatalog.validateArgs("build_structure",a));a.addProperty("material","minecraft:stone");a.addProperty("width",5.5);assertThrows(IllegalArgumentException.class,()->AgentToolCatalog.validateArgs("build_structure",a));}
 @Test void schemaRequiresBuildingInputs(){JsonArray schemas=new JsonArray();AgentToolCatalog.append(schemas);for(var t:schemas){var f=t.getAsJsonObject().getAsJsonObject("function");if(f.get("name").getAsString().equals("build_structure")){var required=f.getAsJsonObject("parameters").getAsJsonArray("required");assertTrue(required.toString().contains("width"));assertTrue(required.toString().contains("token"));}}}
 @Test void commandToolRequiresTokenAndBoundedCommandList(){JsonObject a=JsonParser.parseString("{\"commands\":[\"gamerule keepInventory true\"]}").getAsJsonObject();assertThrows(IllegalArgumentException.class,()->AgentToolCatalog.validateArgs("run_commands",a));a.addProperty("token","t");assertDoesNotThrow(()->AgentToolCatalog.validateArgs("run_commands",a));JsonArray many=new JsonArray();for(int i=0;i<65;i++)many.add("time set day");a.add("commands",many);assertThrows(IllegalArgumentException.class,()->AgentToolCatalog.validateArgs("run_commands",a));}
 @Test void schemasExposeExplicitBoundsAndEnumsToPreventModelGuessing(){
  JsonArray schemas=new JsonArray();AgentToolCatalog.append(schemas);
  boolean checkedInspect=false,checkedRegistry=false;
  for(var t:schemas){
   var f=t.getAsJsonObject().getAsJsonObject("function");
   String name=f.get("name").getAsString();
   var props=f.getAsJsonObject("parameters").getAsJsonObject("properties");
   if(name.equals("inspect_area")){
    checkedInspect=true;
    assertEquals(1,props.getAsJsonObject("radius").get("minimum").getAsInt());
    assertEquals(32,props.getAsJsonObject("radius").get("maximum").getAsInt());
    assertEquals(1,props.getAsJsonObject("y_radius").get("minimum").getAsInt());
    assertEquals(16,props.getAsJsonObject("y_radius").get("maximum").getAsInt());
    assertEquals(-128,props.getAsJsonObject("x").get("minimum").getAsInt());
    assertEquals(128,props.getAsJsonObject("x").get("maximum").getAsInt());
    assertEquals("boolean",props.getAsJsonObject("load_chunks").get("type").getAsString());
   } else if(name.equals("query_registry")){
    checkedRegistry=true;
    assertEquals(2,props.getAsJsonObject("kind").getAsJsonArray("enum").size());
    assertEquals(40,props.getAsJsonObject("limit").get("maximum").getAsInt());
   }
  }
  assertTrue(checkedInspect && checkedRegistry);
 }
 @Test void inspectAreaLoadsNearestUnloadedChunksUpToStrictFixedQuotaAndRespectsBorder(){
  var spec=WorldTools.parseInspectSpec(JsonParser.parseString("{\"radius\":24,\"y_radius\":8,\"x\":32,\"z\":-32}").getAsJsonObject());
  assertEquals(24,spec.radius());assertEquals(8,spec.yRadius());assertTrue(spec.loadChunks());
  assertThrows(IllegalArgumentException.class,()->WorldTools.parseInspectSpec(JsonParser.parseString("{\"radius\":33}").getAsJsonObject()));
  assertThrows(IllegalArgumentException.class,()->WorldTools.parseInspectSpec(JsonParser.parseString("{\"x\":129}").getAsJsonObject()));

  java.util.List<WorldTools.ChunkCoord> loadCalls=new java.util.ArrayList<>();
  // Query around (8, 8) with radius=24 spans chunks cx=-1..2, cz=-1..2 (16 chunks).
  // Suppose only center (0,0) is already loaded, and cx==2 is outside world border (4 chunks).
  var res=WorldTools.resolveInspectChunks(8,8,24,true,
   (cx,cz)->cx<2,
   (cx,cz)->cx==0&&cz==0,
   (cx,cz)->{loadCalls.add(new WorldTools.ChunkCoord(cx,cz));return true;});
  assertEquals(WorldTools.MAX_INSPECT_CHUNK_LOADS,loadCalls.size());
  assertEquals(1,res.alreadyLoaded());
  assertEquals(4,res.newlyLoaded());
  assertEquals(4,res.outsideBorder());
  assertEquals(16-4-1-4,res.unloadedRemaining());
  assertEquals(5,res.readable().size());
  // Nearest 4 unloaded chunks to (0,0) must all be at Chebyshev/Euclidean distance 1 (d^2 == 1), never diagonal/distant first!
  for(var c:loadCalls)assertEquals(1,c.cx()*c.cx()+c.cz()*c.cz());

  // When allowLoad is false (spectator or load_chunks=false), zero chunks are loaded.
  loadCalls.clear();
  var noLoad=WorldTools.resolveInspectChunks(8,8,24,false,(cx,cz)->true,(cx,cz)->cx==0&&cz==0,(cx,cz)->{loadCalls.add(new WorldTools.ChunkCoord(cx,cz));return true;});
  assertTrue(loadCalls.isEmpty());
  assertEquals(0,noLoad.newlyLoaded());
  assertEquals(15,noLoad.unloadedRemaining());
 }
 @Test void everyRegisteredToolSchemaIsStrictlyFixedForGeminiConstrainedDecoding(){
  var allTools=top.goldgom.aibotassist.client.ClientVision.tools(true);
  assertEquals(44,allTools.size());
  for(var el:allTools){
   var fn=el.getAsJsonObject().getAsJsonObject("function");
   String toolName=fn.get("name").getAsString();
   if (toolName.equals("run_server_extension") || toolName.equals("run_extension") || toolName.equals("read_skill")) {
    assertThrows(IllegalArgumentException.class,()->StationChip.forTool(toolName));
   } else if (!toolName.equals("execute_task")) assertDoesNotThrow(()->StationChip.forTool(toolName));
   assertStrictSchemaNode(toolName,fn.getAsJsonObject("parameters"),0);
  }
 }
 @Test void modelReservationsUseGameBalanceAndNeverCountMoreThanFourSecondaryNodes(){
  assertEquals(100,WorkstationRules.modelLoad("provider/new-model"));
  assertEquals(100,WorkstationRules.modelLoad("vendor/gpt-4o-mini"));
  assertEquals(180,WorkstationRules.modelLoad("GPT-4o"));
  assertEquals(320,WorkstationRules.modelLoad("claude-sonnet-4"));
  assertEquals(285,WorkstationRules.modelLoad("deepseek-r1"));
  assertEquals(100,WorkstationRules.modelLoad("deepseek-ai/deepseek-v4-flash"));
  assertEquals(377,WorkstationRules.modelLoad("deepseek-v4-pro"));
  assertEquals(24,WorkstationRules.modelLoad("Qwen/Qwen3-30B-A3B"));
  assertEquals(40,WorkstationRules.modelLoad("openai/gpt-oss-120b"));
  assertEquals(93,WorkstationRules.modelLoad("GLM-4.5-Air"));
  assertEquals(247,WorkstationRules.modelLoad("moonshotai/Kimi-K2-Instruct"));
  assertEquals(77,WorkstationRules.modelLoad("MiniMaxAI/MiniMax-M2"));
  assertEquals(62,WorkstationRules.modelLoad("deepseek-r1-distill-llama-8b"));
  assertEquals(1200,WorkstationRules.modelLoad("claude-opus-4"));
  assertEquals(300,java.util.stream.IntStream.range(0,12).map(WorkstationRules::weight).sum());
 }
 @Test void powerRulesResolveRealProviderIdsAndDoNotLeakTiersAcrossFamilies(){
  var cases = java.util.Map.ofEntries(
   java.util.Map.entry("ft:gpt-4.1-nano-2025-04-14:org:project:id",40),
   java.util.Map.entry("gpt-5.2-pro",1200),
   java.util.Map.entry("openai/gpt-6.2-sol",600),
   java.util.Map.entry("o4-mini-2025-04-16",180),
   java.util.Map.entry("gpt-5.1-codex-max",1200),
   java.util.Map.entry("openai/gpt-oss-120b:nitro",40),
   java.util.Map.entry("gpt-oss-20b-q4_K_M",28),
   java.util.Map.entry("us.anthropic.claude-3-5-sonnet-20241022-v2:0",320),
   java.util.Map.entry("anthropic/claude-3.5-haiku:beta",100),
   java.util.Map.entry("Claude Fable 5 (High)",1600),
   java.util.Map.entry("models/gemini-2.5-flash-lite-preview-06-17",60),
   java.util.Map.entry("Google/Gemini_2.5_Pro",400),
   java.util.Map.entry("Gemini 4 Argon (High)",800),
   java.util.Map.entry("x-ai/grok-4-1-fast-non-reasoning",120),
   java.util.Map.entry("xai/grok-4.1-fast-reasoning",180),
   java.util.Map.entry("grok-4.20-multi-agent",1200),
   java.util.Map.entry("Grok-1",604),
   java.util.Map.entry("qwen-plus-latest",320),
   java.util.Map.entry("qwen3.5:397b",131),
   java.util.Map.entry("qwen3-coder-next:latest",24),
   java.util.Map.entry("qwen3.5-flash",80),
   java.util.Map.entry("qwen3:30b-a3b-q4_K_M",24),
   java.util.Map.entry("qwen3-235b-instruct-2507",170),
   java.util.Map.entry("Qwen/Qwen2.5-72B-Instruct",554),
   java.util.Map.entry("DS-V4.1-Flash-1017",124),
   java.util.Map.entry("dsflash",100),
   java.util.Map.entry("ds-v4-pro",377),
   java.util.Map.entry("deepseek-r1:671b",285),
   java.util.Map.entry("deepseek-r1:32b",247),
   java.util.Map.entry("DeepSeek-R1-0528-Qwen3-8B",62),
   java.util.Map.entry("deepseek-v2-lite-chat",19),
   java.util.Map.entry("ds-v2.5-1210",162),
   java.util.Map.entry("deepseek-coder-v2:16b",19),
   java.util.Map.entry("private/max-ultra-thinking",100),
   java.util.Map.entry("deepseek-unlisted",100),
   java.util.Map.entry("thirdparty/flashy-prototype",100)
  );
  cases.forEach((id,expected)->assertEquals(expected.intValue(),WorkstationRules.modelLoad(id),id));
 }
 private static void assertStrictSchemaNode(String path,JsonObject schema,int depth){
  String type=schema.get("type").getAsString();
  if(type.equals("object")){
   assertTrue(schema.has("additionalProperties")&&schema.get("additionalProperties").isJsonPrimitive()&&!schema.get("additionalProperties").getAsBoolean(),
    "Object must set additionalProperties=false (never map/open) at "+path);
   assertTrue(schema.has("properties")&&schema.get("properties").isJsonObject(),"Missing properties at "+path);
   var props=schema.getAsJsonObject("properties");
   if(depth>0)assertFalse(props.isEmpty(),"Nested object must declare explicit properties for Gemini compatibility at "+path);
   for(var entry:props.entrySet())assertStrictSchemaNode(path+"."+entry.getKey(),entry.getValue().getAsJsonObject(),depth+1);
  } else if(type.equals("array")){
   assertTrue(schema.has("items")&&schema.get("items").isJsonObject(),"Array must declare items schema at "+path);
   assertStrictSchemaNode(path+"[]",schema.getAsJsonObject("items"),depth+1);
  }
 }
}
