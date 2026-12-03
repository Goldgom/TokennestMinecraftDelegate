package top.goldgom.aibotassist;

import com.google.gson.*;
import java.util.*;
import top.goldgom.aibotassist.api.AgentCapability;

public final class AgentToolCatalog {
    public static final Set<String> NAMES = Set.of(
        "interact_block", "fakeplayer_control", "capture_fakeplayer", "inspect_area", "inspect_inventory", "query_recipes",
        "plan_resources", "find_workstations", "craft_items", "process_items", "get_task_status",
        "verify_result", "preview_task", "build_structure", "repair_structure", "cancel_task",
        "get_operation_history", "manage_waypoints", "inspect_entities", "query_game_rules", "run_commands",
        "query_environment", "query_registry", "inspect_machine", "command_help", "run_advanced_command",
        "world_snapshot", "read_server_diagnostics", "machine_blueprint", "nearby_storage", "run_server_extension"
    );

    private static volatile boolean registered;

    public static void ensureRegistered() {
        if (!registered) append(new JsonArray());
    }

    public static void append(JsonArray tools) {
        addDispatcher(tools,"run_server_extension","Run an advertised server operation from list_extensions.server_operations as the current player. arguments is a JSON object encoded as a string.","id:string,arguments:string");
        add(tools, AgentCapability.PERCEPTION, "inspect_area",
            "区域地形/遮挡/访问状态勘察。radius水平半径范围1..32（默认6），y_radius垂直半径范围1..16（默认4），x/y/z为相对玩家当前位置的查询中心偏移（范围-128..128，默认0）。load_chunks默认true：遇到世界边界内未加载区块时由近及远尝试加载，但严格限制单次调用最多加载4个区块（超出部分跳过并在chunks_unloaded_remaining报告）。返回origin为查询中心绝对坐标，最多512个由近及远的非空气格，规划建筑时需换算到固定origin。不读容器内容。",
            "radius:integer:1:32,y_radius:integer:1:16,x:integer:-128:128,y:integer:-128:128,z:integer:-128:128,load_chunks:boolean");
        add(tools, AgentCapability.CRAFTING, "inspect_inventory", "查询提问者库存及工具耐久。", "");
        add(tools, AgentCapability.CRAFTING, "nearby_storage", "查找六格内箱子/木桶里的材料，search可按item过滤；take按绝对坐标和item/count取料；sort按物品ID整理指定箱子。", "action:string:search|take|sort,x:integer,y:integer,z:integer,item:string,count:integer:1:4096");
        add(tools, AgentCapability.KNOWLEDGE, "query_recipes",
            "查询真实服务器配方及所需设备，item为目标物品ID；type可选all/crafting/smelting/blasting/smoking/campfire_cooking/stonecutting/smithing；limit范围1..32。",
            "item:string,type:string:all|crafting|smelting|blasting|smoking|campfire_cooking|stonecutting|smithing,limit:integer:1:32,offset:integer:0:10000");
        add(tools, AgentCapability.CRAFTING, "plan_resources",
            "只读模拟递归合成，报告缺料，不改库存。单目标传 item+count，多目标传 items 数组（每项含 item 与 count，最多16项；勿同时传 items 与 item）。",
            "items:goal_list,item:string,count:integer:1:4096");
        add(tools, AgentCapability.CRAFTING, "find_workstations",
            "查询附近合法设备及公共占用状态（radius范围1..8默认4，limit范围1..64默认32），不读取其他人物品。",
            "radius:integer:1:8,limit:integer:1:64");
        add(tools, AgentCapability.CRAFTING, "craft_items",
            "实际制作普通合成物品。单目标传 item+count，多目标传 items 数组（二选一），模式1/2内置3×3，模式3/4优先用执行单元（2×2，装合成模块后3×3）；缺单元或网格不够时，生存假人会操作玩家附近最近的可用工作台。可使用背包、所连执行器仓位和物流网络材料；waiting_delivery 表示已请求 Create 包裹，送达后再调用。",
            "item:string,count:integer:1:4096,items:goal_list");
        add(tools, AgentCapability.CRAFTING, "process_items",
            "真实设备加工。device可选furnace/smoker/blast_furnace/brewing_stand；炉类需input、count(1..64)、fuel(minecraft:coal或minecraft:charcoal)、fuel_count(1..64)；brewing_stand需ingredient及potion_slots(1到3个主库存槽号0..35)，消耗1烈焰粉。返回task_id。",
            "device:string:furnace|smoker|blast_furnace|brewing_stand,input:string,count:integer:1:64,fuel:string,fuel_count:integer:1:64,ingredient:string,potion_slots:array");
        add(tools, AgentCapability.REASONING, "get_task_status", "查询个人加工任务状态，task_id必填，wait_ticks范围0..1200（最多等待60秒）。", "task_id:string,wait_ticks:integer:0:1200");
        add(tools, AgentCapability.REASONING, "cancel_task", "取消本人任务并结算未消耗原料，不撤销已完成操作。", "task_id:string");
        addSchema(tools, AgentCapability.CONSTRUCTION, "preview_task",
            "只预检方案，不执行不扣料；参数结构与execute_task完全一致（坐标相对固定origin每轴-128..128；方块状态直接写在block字符串方括号内如 minecraft:repeater[facing=west,delay=2] 或 state 字段）。",
            planParametersSchema());
        add(tools, AgentCapability.CONSTRUCTION, "build_structure",
            "参数化生成并执行标准结构：kind仅限house/wall/bridge/stairs，width/depth范围3..64，height范围2..64，facing可选north/south/east/west。palette可分别设置wall/floor/roof/frame/window方块ID。红石电路与自定义造型请用execute_task而非本工具。",
            "token:string,kind:string:house|wall|bridge|stairs,width:integer:3:64,depth:integer:3:64,height:integer:2:64,material:string,palette:palette_obj,facing:string:north|south|east|west");
        add(tools, AgentCapability.CONSTRUCTION, "verify_result", "验证本人建筑task_id的实际方块差异。", "task_id:string");
        add(tools, AgentCapability.CONSTRUCTION, "repair_structure", "按本人建筑记录补差异，使用有效观察token及原task_id。", "token:string,task_id:string");
        add(tools, AgentCapability.REASONING, "get_operation_history", "本人最近32条操作结果，服务器重启清除。", "");
        add(tools, AgentCapability.PERCEPTION, "manage_waypoints", "个人标记 action可选list/set/delete，set记录当前脚下；name仅限汉字字母数字_-（1..32字）。", "action:string:list|set|delete,name:string");
        add(tools, AgentCapability.PERCEPTION, "inspect_entities", "附近12格内生物类型、距离和敌对性，不自动攻击。", "");
        add(tools, AgentCapability.PERCEPTION, "query_game_rules", "读取当前维度、时间、天气与相关规则。", "");
        add(tools, AgentCapability.PERCEPTION, "query_environment", "查询服务器模组、配方类型和真实权限。", "");
        add(tools, AgentCapability.KNOWLEDGE, "query_registry",
            "分页查实际注册方块或物品：kind可选blocks或items（默认blocks），query按ID子串过滤，limit范围1..40（默认20），方块返回合法状态属性及全部可选值。",
            "kind:string:blocks|items,query:string,offset:integer:0:100000,limit:integer:1:40");
        add(tools, AgentCapability.PERCEPTION, "inspect_machine",
            "绝对整数坐标x/y/z，读取已加载区块方块状态、邻接方块、六侧红石输入；所有者/OP可读机器NBT和库存。",
            "x:integer,y:integer:-2048:2048,z:integer");
        add(tools, AgentCapability.ACTUATION, "command_help", "读取玩家可用的原版及模组指令，root可查询具体命令根语法（不带斜杠）。", "root:string");
        add(tools, AgentCapability.ACTUATION, "run_advanced_command",
            "玩家实际OP/作弊权限下执行一条原版或模组命令（支持execute、gamemode、data等）。需先observe_world取得token；命令~相对实时执行位置而非固定建造原点。",
            "token:string,command:string");
        add(tools, AgentCapability.KNOWLEDGE, "world_snapshot",
            "所有者/OP：action可选create/status/list/nbt/text/chunk。create后台复制存档；后续操作必填snapshot_id，limit范围1..80。",
            "action:string:create|status|list|nbt|text|chunk,snapshot_id:string,file:string,path:string,chunk_x:integer,chunk_z:integer,offset:integer:0:1000000,limit:integer:1:80");
        add(tools, AgentCapability.KNOWLEDGE, "read_server_diagnostics",
            "管理员只读服务器崩溃报告/最新日志；省略file列文件，指定file读末尾，length范围1..16000字节。",
            "file:string,offset:integer:0:100000000,length:integer:1:16000");
        add(tools, AgentCapability.KNOWLEDGE, "machine_blueprint",
            "返回服务端实际机器蓝图（不执行）。搭建 AI 算力服务器请用 ai_workstation，搭建 AI 执行单元请用 ai_execution_unit，x/y/z 为主控台相对观察原点的偏移，默认 (0,0,4)。auto_crafter需单原料普通配方recipe_id；facing可选north/south/east/west。",
            "kind:string:auto_smelter|repeater_clock|auto_crafter|ai_workstation|ai_execution_unit,facing:string:north|south|east|west,recipe_id:string,x:integer,y:integer,z:integer");
        add(tools, AgentCapability.ACTUATION, "interact_block",
            "从玩家当前位置通过生存假人右键可触及的方块。x/y/z为绝对坐标，可指定可见面face、潜行sneak；默认空手，slot 指定背包材料；困难模式用 executor_tool 指定执行单元中已装工具的物品 ID。方块放置使用建造工具。检查interaction_result及实际状态，不能操作弹窗。",
            "x:integer,y:integer,z:integer,face:string:up|down|north|south|east|west,slot:integer:0:35,executor_tool:string,sneak:boolean");
        add(tools, AgentCapability.ACTUATION, "fakeplayer_control",
            "存档所有者/OP：控制 AI 执行单元放出的本人唯一赛博机器人假人（全程平滑飞行与转向动画，禁止瞬移；选项3/4需连接在线AI执行单元）。除常规远程作业外，适用于没有直接适配兼容的模组世界内操作（如 equip 查实的模组扳手/配置器/物品或 minecraft:air、按需 sneak 潜行，对目标方块指定 face 执行 use_block/break，或 attack 非玩家实体以触发真实玩家交互钩子）。action可选spawn/status/teleport/look/move/stop/sneak/equip/use_block/break/attack/remove；teleport与move均为逐tick平滑飞行，交互前须用status确认moving=false；use_block/break/attack目标须在假人眼睛6格内且视线无遮挡。不支持点击模组GUI菜单，模式3/4的equip选择执行单元实有工具或背包材料，break自动选工具，attack需要近战武器，status的selected_item是待使用的物品，操作后须核查interaction_result并实地验证；生存模式远程交互需玩家授权。",
            "action:string:spawn|status|teleport|look|move|stop|sneak|equip|use_block|break|attack|remove,x:number,y:number,z:number,dimension:string,yaw:number,pitch:number,dx:number,dy:number,dz:number,ticks:integer:1:200,enabled:boolean,item:string,count:integer:1:64,face:string:down|up|north|south|west|east,entity_id:integer,load_chunks:boolean");
        add(tools, AgentCapability.VISION, "capture_fakeplayer",
            "所有者/OP：从假人眼睛或指定绝对x/y/z位置生成局部方块模型渲染图。radius范围4..16（默认16），fov范围30..110，target_x/y/z须在48格内。与capture_view/map共用每请求3张预算。",
            "x:number,y:number,z:number,dimension:string,yaw:number,pitch:number,target_x:number,target_y:number,target_z:number,fov:number:30:110,radius:integer:4:16,load_chunks:boolean");
        addCommands(tools);
        registered = true;
    }

    /** Strict, fixed-property JSON Schema shared by execute_task and preview_task (no bare objects or dynamic key maps). */
    public static JsonObject planParametersSchema() {
        return JsonParser.parseString("""
            {
              "type": "object",
              "properties": {
                "token": {"type": "string"},
                "plan": {
                  "type": "object",
                  "properties": {
                    "reply": {"type": "string"},
                    "volumes": {
                      "type": "array",
                      "maxItems": 64,
                      "description": "按顺序展开体积（底座、墙面、整排同向元件等），后面覆盖前面；坐标相对固定origin。",
                      "items": {
                        "type": "object",
                        "properties": {
                          "kind": {"type": "string", "enum": ["box", "ellipsoid"]},
                          "from": {
                            "type": "object",
                            "properties": {
                              "x": {"type": "integer", "minimum": -128, "maximum": 128},
                              "y": {"type": "integer", "minimum": -128, "maximum": 128},
                              "z": {"type": "integer", "minimum": -128, "maximum": 128}
                            },
                            "required": ["x", "y", "z"],
                            "additionalProperties": false
                          },
                          "to": {
                            "type": "object",
                            "properties": {
                              "x": {"type": "integer", "minimum": -128, "maximum": 128},
                              "y": {"type": "integer", "minimum": -128, "maximum": 128},
                              "z": {"type": "integer", "minimum": -128, "maximum": 128}
                            },
                            "required": ["x", "y", "z"],
                            "additionalProperties": false
                          },
                          "block": {"type": "string", "description": "方块ID，可直接带状态如 minecraft:repeater[facing=west,delay=2]"},
                          "state": {"type": "string", "description": "可选逗号分隔状态如 facing=west,delay=2"}
                        },
                        "required": ["kind", "from", "to", "block"],
                        "additionalProperties": false
                      }
                    },
                    "blocks": {
                      "type": "array",
                      "description": "逐格精细放置（最后覆盖volumes）；方块状态直接写在block如 minecraft:lever[face=floor,facing=north] 或 state 字段。",
                      "items": {
                        "type": "object",
                        "properties": {
                          "x": {"type": "integer", "minimum": -128, "maximum": 128},
                          "y": {"type": "integer", "minimum": -128, "maximum": 128},
                          "z": {"type": "integer", "minimum": -128, "maximum": 128},
                          "block": {"type": "string", "description": "方块ID，支持内联状态如 minecraft:repeater[facing=west,delay=2]"},
                          "state": {"type": "string", "description": "可选逗号分隔方块状态如 facing=west,delay=2"},
                          "nbt": {"type": "string"}
                        },
                        "required": ["x", "y", "z", "block"],
                        "additionalProperties": false
                      }
                    },
                    "removals": {
                      "type": "array",
                      "items": {
                        "type": "object",
                        "properties": {
                          "x": {"type": "integer", "minimum": -128, "maximum": 128},
                          "y": {"type": "integer", "minimum": -128, "maximum": 128},
                          "z": {"type": "integer", "minimum": -128, "maximum": 128}
                        },
                        "required": ["x", "y", "z"],
                        "additionalProperties": false
                      }
                    },
                    "commands": {
                      "type": "array",
                      "items": {"type": "string"}
                    }
                  },
                  "additionalProperties": false
                }
              },
              "required": ["token", "plan"],
              "additionalProperties": false
            }
            """).getAsJsonObject();
    }

    private static void addCommands(JsonArray tools) {
        JsonObject properties = new JsonObject();
        JsonObject token = new JsonObject();
        token.addProperty("type", "string");
        properties.add("token", token);
        JsonObject commands = new JsonObject();
        commands.addProperty("type", "array");
        commands.addProperty("minItems", 1);
        commands.addProperty("maxItems", CommandPolicy.MAX_COMMANDS);
        JsonObject item = new JsonObject();
        item.addProperty("type", "string");
        commands.add("items", item);
        properties.add("commands", commands);
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", properties);
        JsonArray required = new JsonArray();
        required.add("token");
        required.add("commands");
        schema.add("required", required);
        schema.addProperty("additionalProperties", false);
        addSchema(tools, AgentCapability.ACTUATION, "run_commands",
            "执行玩家有权限的原版命令，最多64条；必须先observe_world取得token。支持fill、setblock、clone、place等大规模编辑，以及gamerule、时间、天气、传送等操作；不提升权限，不执行被禁止命令。每条命令可带或不带开头斜杠。",
            schema);
    }

    private static void addSchema(JsonArray tools, AgentCapability capability, String name, String desc, JsonObject schema) {
        StationChip.registerTool(name, Objects.requireNonNull(capability));
        addRawSchema(tools, name, desc, schema);
    }

    private static void addRawSchema(JsonArray tools, String name, String desc, JsonObject schema) {
        JsonObject f = new JsonObject();
        f.addProperty("name", name);
        f.addProperty("description", desc);
        f.add("parameters", schema);
        JsonObject t = new JsonObject();
        t.addProperty("type", "function");
        t.add("function", f);
        tools.add(t);
    }

    private static void addDispatcher(JsonArray tools, String name, String desc, String fields) {
        addInternal(tools, null, name, desc, fields);
    }

    private static void add(JsonArray tools, AgentCapability capability, String name, String desc, String fields) {
        addInternal(tools, Objects.requireNonNull(capability), name, desc, fields);
    }

    private static void addInternal(JsonArray tools, AgentCapability capability, String name, String desc, String fields) {
        if (capability != null) StationChip.registerTool(name, capability);
        JsonObject properties = new JsonObject();
        for (String field : fields.split(",")) {
            if (field.isBlank()) continue;
            String[] parts = field.split(":");
            JsonObject prop;
            if (parts[1].equals("palette_obj")) {
                prop = JsonParser.parseString("""
                    {"type":"object","properties":{
                      "wall":{"type":"string"},"floor":{"type":"string"},"roof":{"type":"string"},
                      "frame":{"type":"string"},"window":{"type":"string"}
                    },"additionalProperties":false}
                    """).getAsJsonObject();
            } else if (parts[1].equals("goal_list")) {
                prop = JsonParser.parseString("""
                    {"type":"array","maxItems":16,"items":{"type":"object","properties":{
                      "item":{"type":"string"},"count":{"type":"integer","minimum":1,"maximum":4096}
                    },"required":["item","count"],"additionalProperties":false}}
                    """).getAsJsonObject();
            } else {
                prop = new JsonObject();
                prop.addProperty("type", parts[1]);
                if (parts[1].equals("array")) {
                    JsonObject item = new JsonObject();
                    item.addProperty("type", "integer");
                    prop.add("items", item);
                } else if (parts[1].equals("string") && parts.length >= 3 && parts[2].contains("|")) {
                    JsonArray enums = new JsonArray();
                    for (String opt : parts[2].split("\\|")) enums.add(opt);
                    prop.add("enum", enums);
                } else if ((parts[1].equals("integer") || parts[1].equals("number")) && parts.length >= 4) {
                    prop.addProperty("minimum", Long.parseLong(parts[2]));
                    prop.addProperty("maximum", Long.parseLong(parts[3]));
                }
            }
            properties.add(parts[0], prop);
        }
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", properties);
        schema.addProperty("additionalProperties", false);
        JsonArray required = new JsonArray();
        required(name).forEach(required::add);
        schema.add("required", required);
        addRawSchema(tools, name, desc, schema);
    }

    public static List<String> required(String tool) {
        return switch (tool) {
            case "run_server_extension" -> List.of("id");
            case "fakeplayer_control", "nearby_storage" -> List.of("action");
            case "build_structure" -> List.of("token", "kind", "width", "depth", "height");
            case "preview_task" -> List.of("token", "plan");
            case "repair_structure" -> List.of("token", "task_id");
            case "get_task_status", "cancel_task", "verify_result" -> List.of("task_id");
            case "run_commands" -> List.of("token", "commands");
            case "run_advanced_command" -> List.of("token", "command");
            case "inspect_machine", "interact_block" -> List.of("x", "y", "z");
            case "machine_blueprint" -> List.of("kind");
            case "query_recipes" -> List.of("item");
            case "process_items" -> List.of("device");
            default -> List.of();
        };
    }

    public static void validateArgs(String tool, JsonObject args) {
        if (args == null) throw new IllegalArgumentException("工具参数args必须为对象");
        for (String key : required(tool)) {
            if (!args.has(key) || args.get(key).isJsonNull()) {
                throw new IllegalArgumentException("工具 " + tool + " 缺少必填参数：" + key);
            }
        }
        if (tool.equals("nearby_storage")) {
            String action = args.get("action").getAsString();
            List<String> fields = switch (action) {
                case "search" -> List.of();
                case "take" -> List.of("x", "y", "z", "item", "count");
                case "sort" -> List.of("x", "y", "z");
                default -> throw new IllegalArgumentException("未知箱子操作");
            };
            for (String key : fields) if (!args.has(key) || args.get(key).isJsonNull()) throw new IllegalArgumentException("箱子操作缺少参数 " + key);
        }
        if (tool.equals("fakeplayer_control")) {
            String action = args.get("action").getAsString();
            List<String> fields = switch (action) {
                case "spawn", "status", "teleport", "look", "move", "stop", "remove" -> List.of();
                case "equip" -> List.of("item");
                case "sneak" -> List.of("enabled");
                case "use_block", "break" -> List.of("x", "y", "z");
                case "attack" -> List.of("entity_id");
                default -> throw new IllegalArgumentException("不支持的假人action");
            };
            for (String field : fields) {
                if (!args.has(field) || args.get(field).isJsonNull()) {
                    throw new IllegalArgumentException(action + "缺少" + field);
                }
            }
        }
        if (tool.equals("build_structure")) {
            for (String key : List.of("width", "depth", "height")) {
                try {
                    args.get(key).getAsBigDecimal().intValueExact();
                } catch (Exception e) {
                    throw new IllegalArgumentException(key + "必须为整数");
                }
            }
            fallbackMaterial(args);
        }
        if (tool.equals("run_commands")) {
            if (!args.get("commands").isJsonArray()) throw new IllegalArgumentException("commands必须为数组");
            var commands = args.getAsJsonArray("commands");
            if (commands.isEmpty() || commands.size() > CommandPolicy.MAX_COMMANDS) {
                throw new IllegalArgumentException("commands数量必须1到" + CommandPolicy.MAX_COMMANDS);
            }
            for (var command : commands) {
                if (!command.isJsonPrimitive() || !command.getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException("commands中的每项必须是字符串");
                }
            }
        }
    }

    public static String fallbackMaterial(JsonObject args) {
        if (args.has("material") && !args.get("material").isJsonNull() && !args.get("material").getAsString().isBlank()) {
            return args.get("material").getAsString();
        }
        if (args.has("palette") && args.get("palette").isJsonObject()) {
            JsonObject palette = args.getAsJsonObject("palette");
            if (palette.has("wall") && !palette.get("wall").isJsonNull()) return palette.get("wall").getAsString();
            for (var value : palette.entrySet()) {
                if (!value.getValue().isJsonNull()) return value.getValue().getAsString();
            }
        }
        throw new IllegalArgumentException("build_structure需要material或非空palette；请补全建筑材料");
    }

    private AgentToolCatalog() {}
}
