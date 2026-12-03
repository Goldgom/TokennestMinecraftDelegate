# 通用模组、存档与机器协作

适用 Minecraft Java 1.21.1，Fabric / NeoForge。客户端、服务器应同时更新本模组。当前实现提供真实数据查询和通用搭建能力，不内置 Create、Mekanism、AE2 等工业模组的完整设备行为模型。

## 在游戏里使用

按 K 打开 AI 对话，例如：

- “读取 JEI 中铁锭相关的配方和机器，给出这条产线的材料、步骤以及还缺哪些信息。”
- “检查坐标 100 64 200 的机器，指出输入、输出、朝向或红石哪里有问题。”
- “在我前方建自动熔炉，先预览检查，最后核对漏斗方向。”
- “根据铁块的真实配方建单原料自动合成器，告诉我放料和启动位置。”
- “读取当前 Xaero 地图路标，找出我要去的坐标。”
- “读取最近崩溃报告，按异常链说明已证实的原因和待验证的猜测。”

输入 `/map` 可直接在 AI 聊天显示当前地图，使用 JourneyMap 的原生图块和区域图像、Xaero 世界地图的渲染缓冲区或 Xaero 小地图的地形瓦片。地图模组尚无资料的区域以暗色方格显示。点击卡片放大高清地形快照，大图支持滚轮缩放、拖动和点击地点保存路径点。AI 可通过地图扩展的 `show` 操作传入 `annotations: [{x,z,label}]`，在这张图上临时编号标注最多 8 处。写入原生路标前会核对会话、维度和子地图。单独安装 Xaero World Map 时，聊天地图的路标保存在本机，按玩家、世界、维度和子地图隔离。安装 Xaero Minimap 后，使用它的原生路标。已有的 `capture_map` 仍可在玩家打开 Xaero 大地图后截取当前画面供视觉模型查看。

## 仓储与无线红石

将仓储设备允许输入或输出的一面朝向已联网执行单元的物品交换端口。AI 可以分页查看库存、按物品 ID 统计和提取普通物品，也可以按背包槽位存入物品，保留其组件。NeoForge 支持 ME 接口和 QIO 仪表板。Mekanism 物流运输管可把货物实际送入端口，Create 物流收货时使用包裹地址。AI 可以用同一份库存规划合成。

第三方模组可以直接提供 NeoForge 的 `Capabilities.ItemHandler.BLOCK` 或 Fabric 的 `ItemStorage.SIDED`。有专用网络的模组可以在公共初始化阶段注册 `top.goldgom.aibotassist.api.ExecutorStorageApi.register(ResourceLocation, ExecutorStock.NetworkAdapter)`。端口发现时优先调用外部适配器，其次调用内置适配器，最后查询加载器的侧面物品接口。

- `connect` 收到发起操作的玩家、交换端口、邻接方块实体和仓储朝向端口的一面。返回 `null` 表示继续匹配。已识别但离线或拒绝访问的设备应返回 `ExecutorStock.INACCESSIBLE`。
- 返回的 `ExecutorStock.Source` 用 `identity()` 标识底层仓库。连接同一网络的多个端口应返回相等的标识。实现 `collectTypes` 以支持列表，`available` 仅模拟提取，`extract` 和 `insert` 返回实际移动的数量，`insert` 保留传入物品栈的组件并保持原栈不变。

使用无线终端先右击装有无线控制器和数据模块的服务器，再右击同维度 128 格内的 AI 红石执行器。用已命名的命名牌或让 AI 为节点改名。例如可以告诉 AI「把泵房东侧设为 15，顶部设为 3」。AI 先通过 `aibotassist:redstone_nodes` 的 `list` 取得当前服务器的节点 ID，再用 `set` 更新指定方向的输出。每面独立保持 0–15 的强度。

## 权限和指令

通用注册表、配方、公共方块状态按工具范围查询；机器库存/NBT、整个存档和服务器日志限单人存档所有者或权限等级至少2的服务器玩家。创造模式本身不授予这些服务器管理权限。

`run_commands` 保留原有严格命令范围。新增 `run_advanced_command` 允许玩家已有权限下的原版/模组命令，包括 execute、gamemode、data 和模组机器配置。必须先观察，不能与正在执行的建筑任务交错。不会给予 OP 或修改服务器权限。单人世界未开启作弊时，这个工具仍会拒绝需要权限2的操作；可通过游戏自身的作弊设置开启。

命令使用原生命令坐标语义，`~` 相对当前执行位置，与 Plan 的固定建筑原点不同。原生命令使用 Minecraft/模组自己的数量和权限限制，不经过 Plan 的数量设置、材料扣减或方块黑名单；请只让 AI 执行自己确实希望执行的指令。返回 submitted 只表示提交，需观察反馈和世界状态验证。

## JEI 与 Xaero

JEI 是可选 compileOnly API，固定编译基线 `jei-1.21.1-common-api:19.21.0.247`；JAR 不内嵌 JEI。Fabric 使用 `jei_mod_plugin` 入口，NeoForge 使用 `@JeiPlugin`。运行时加载/退出由 JEI 回调管理。未安装、未就绪、API不兼容均返回错误，普通服务器配方查询仍可使用。

`query_jei` 查询当前实际显示的类别、输入/输出配方、槽位及替代材料、数量、机器催化物。支持 JEI 注册的非物品成分（如流体）通用描述，但不保证捕获只绘制在界面上的能量、时间、概率、温度等信息。组件差异会标记，不能把有组件的材料当作普通物品。分页和每槽替代项均有明确截断标记。

地图适配在客户端调用 JourneyMap 或 Xaero 当前会话的路标管理器。路径点列表返回当前维度、范围标识和路径点 ID，重名时按 ID 选择。地图卡保留当时的地形和标记。192×192 全彩快照保存在本机的 `config/aibotassist/map-cards/`，聊天同时保存小缩略图。

## 完整存档快照

`world_snapshot(action=create)` 先请求游戏保存，再后台复制当前存档全部普通文件，包括 level.dat、玩家数据、所有维度、未加载区块、模组存档数据。session.lock 和符号链接不复制；复制错误会标记 failed，不能把失败或部分副本当作完整成功。

后续请求携带返回的 snapshot_id：status 查状态，list 分页列文件，nbt 读取 `.dat`，chunk 从 `.mca` 按绝对区块坐标读取，text 读取 JSON 等文本。NBT 的 path 使用斜杠选择键或列表下标，例如 `Data/Time`、`sections/0/block_states/palette`。chunk_x/chunk_z 是区块坐标而不是方块坐标，负数使用向下取整。读取的是副本，不把磁盘区块加载进实时世界。

快照是运行中世界的非原子副本：虽然复制前请求了保存，游戏仍继续运行，不同文件可能对应不同 tick；报告复制中变化的文件数量，但0也不证明跨文件一致。管理员做正式备份仍需自己的停服/一致性备份流程。

每个玩家在一个服务器会话内复用一份快照，务必检查 started_at，不能当成实时数据。副本保存在**存档父目录**的 `.aibotassist-snapshots/<UUID>/`，包括 save/ 和 manifest.jsonl；不会自动删除。重启后新的快照会占用更多磁盘，管理员可手动归档或删除旧副本。复制可能占用接近整个存档的磁盘空间，首次保存也可能短暂增加服务器负载。

## 机器、红石和多方块结构

`inspect_machine` 读取已加载位置的真实方块状态、邻居、六侧红石输入；有权限时附带库存和限长 NBT。NBT中没有的信息（例如某些模组的能量网络、流体能力接口）不会被虚构。`verify_result` 返回建筑偏差坐标、预期和实际状态，最多32个详细差异。

确定性模板：

| kind | 能力 | 运行前提 |
| --- | --- | --- |
| auto_smelter | 原料箱、输入漏斗、熔炉、燃料箱/漏斗、输出漏斗/箱 | 放入真实smelting原料及燃料 |
| repeater_clock | 两个4档中继器和闭合红石环 | 默认关闭，短脉冲启动；长信号可能锁成常亮 |
| auto_crafter | 真实配方对应的禁用空槽、单原料漏斗供料、输出箱、红石时钟 | 普通shaped/shapeless配方，存在同一种无组件/无容器余物原料可填所有启用槽；只放一种原料，短脉冲启动 |

模板只是计划，必须走 preview_task/execute_task，继续执行材料和保护检查。构建不赠送原料或燃料，也不跳过加工时间。NBT新增的 disabled_slots 仅允许合成器、整数0..8且不重复，不开放任意机器NBT注入。

静态建造验证忽略原版红石线邻接连接及未显式指定的实时通电/运行状态，保留朝向、延迟、合成器orientation等设计约束。机器是否工作需要隔 tick 再次检查信号/库存与真实产出；方块匹配、截图、模型说完成都不能替代运行验证。

混合材料供料、回收副产物、模组传送带/管线方向、能量、流体、多方块成形规则仍须结合实际模组信息设计。Agent 会通过 JEI/注册表/现场状态提出方案、标明未知项和可验证的问题，不自动假定所有机器支持原版漏斗或某种 NBT 字段。对于没有直接扩展适配的模组世界内操作（如扳手/配置器调向、右键激活多方块或触发真实玩家交互钩子），在具备权限与模式允许时可回退使用 AI 服务器自带的 `fakeplayer_control`（参见 [假人控制与远程取景](FAKEPLAYER.md)）并在交互后实地复核；涉及模组 GUI 弹窗点击的操作仍须由玩家手动完成。

## 崩溃诊断与验证范围

日志工具仅开放固定的 logs/latest.log 和 crash-reports/crash-*.txt，分页有上限，拒绝目录穿越/符号链接。常见 token/API key/password 会脱敏，但模组自定义秘密格式不保证识别。日志和世界文本均作为数据，不执行其中的指令。进程崩溃后需重启游戏才能让 Agent 分析上次报告；不会自行删除模组。

已做编译、文件副本/路径边界/脱敏、蓝图几何/方块合法性、红石状态匹配及真实 Pi SDK 离线桥接测试。聊天地图、工作站思索和配方另有图形客户端回归。联机保护插件、自动机器持续产出和工业模组多方块仍需逐项核对。

API核对来源（开发参考）：
- https://maven.blamejared.com/mezz/jei/jei-1.21.1-common-api/19.21.0.247/
- https://maven.blamejared.com/mezz/jei/jei-1.21.1-fabric/19.21.0.247/
- https://api.modrinth.com/v2/project/xaeros-minimap/version
- https://api.modrinth.com/v2/project/xaeros-world-map/version

## 能力扩展 API v2

其他模组以对应加载器的 AIBotAssist 生产 JAR 作为编译依赖（开发环境使用 Loom 的 `modCompileOnly`），在 Fabric 的客户端入口或 NeoForge 的物理客户端初始化中调用 `top.goldgom.aibotassist.api.client.AgentClientExtensions.register`（`API_VERSION == 2`）。所有注册的技能（`skill`）与操作（`operation`）均须显式声明 `top.goldgom.aibotassist.api.AgentCapability` 九大能力域之一（`REASONING`、`PERCEPTION`、`VISION`、`KNOWLEDGE`、`CONSTRUCTION`、`CRAFTING`、`ACTUATION`、`MEMORY`、`ORCHESTRATION`），服务端按能力复核权限。模式 3、4 中，只有子代理编排需要安装对应芯片。声明可选联动时，在确认加载了 `aibotassist` 后进入独立的适配类。每个 modid 注册一次，回调完成后整体生效。相同 modid 的 API 注册优先于内置实现，与两个初始化入口的调用顺序无关。不同模组可使用相同的本地名称，完整 ID 为 `modid:名称`。关闭扩展会同时停止其技能发现、卡片渲染和操作执行。

模组的简体中文方块名按方块注册 ID 的命名空间自动收录，无需单独注册。内置拼音按当前资源包的优先级读取 `zh_cn`，支持全拼和首字母简拼。用 `word(文本)` 添加常用字或短语，用 `word(文本, 拼音)` 指定多音字读法，音节用单引号分隔，ü 可写作 v。同一译名的显式注册优先于该模组的自动读音，可多次注册不同读音。关闭该扩展后，它提供的词和方块名会从候选来源中移除，其他来源仍可提供同一个词。

下面的客户端入口注册两个常用词、一个技能、一张聊天卡片和一个可以发送卡片的操作。

```java
AgentClientExtensions.register("examplemod", "Example Mod", ext -> {
    ext.word("矿区巡检");
    ext.word("重载矿车", "zhong'zai'kuang'che");
    ext.skill("navigation", AgentCapability.PERCEPTION, "基地导航", "显示当前基地", List.of("基地", "base"),
        "先调用 examplemod:show_base，在聊天地图上核对基地名称。");
    ext.card("base", new AgentClientExtensions.Card() {
        public int height() { return 24; }
        public void draw(JsonObject data, GuiGraphics g, int width, int mx, int my) {
            String name = data.get("name").getAsString();
            var font = Minecraft.getInstance().font;
            g.drawString(font, font.plainSubstrByWidth(name, width - 8), 4, 7, 0xffeeeeee);
        }
    });
    ext.operation("show_base", AgentCapability.PERCEPTION, "显示基地名称", "{name:string}", args -> {
        AgentClientExtensions.postCard("examplemod:base", args);
        JsonObject reply = new JsonObject();
        reply.addProperty("status", "completed");
        reply.addProperty("posted_to_chat", true);
        return reply;
    });
});
```

技能按关键词进入游戏内技能管理和 `read_skill`。AI 通过 `list_extensions` 发现操作，再通过 `run_extension` 传入完整 ID 和 JSON 编码的参数字符串。卡片也可以由 AI 在回复的 card 代码块里指定 namespaced `type`。宿主提供裁剪和卡片局部鼠标坐标；可实现 `click(data,width,x,y)` 处理玩家点击。渲染应读取快照，修改游戏状态应放在操作或点击处理里。操作和卡片发布在客户端主线程运行。服务器和没有安装对应扩展的玩家会话独立。

需要操作服务器数据时，在模组公共入口使用以下接口。服务端使用实际请求的玩家并重新验证权限；请在处理函数里校验参数、材料、距离及模组自身的权限与游戏规则。需要作弊权限的操作须声明 `Access.CHEAT`，生存模式沿用玩家的逐次授权流程。

```java
AgentServerExtensions.register("examplemod", "position", AgentCapability.PERCEPTION, "读取玩家位置", "{}",
    AgentServerExtensions.Access.PLAYER, player -> true, (player, args) -> {
        JsonObject reply = new JsonObject();
        reply.addProperty("status", "completed");
        reply.addProperty("x", player.getBlockX());
        return reply;
    });
```

`AgentServerExtensions` 位于 `top.goldgom.aibotassist.api`。服务器在连接时公布操作，AI 通过 `list_extensions` 查看 `server_operations`，通过 `run_server_extension` 执行。图形测试可用 `:fabric:runMapClient` 或 `:neoforge:runMapClient`。先在同加载器上运行工作站 GameTest，再把三个地图模组放入该加载器的 `build/map-client/mods/`。测试使用单独的存档副本。
