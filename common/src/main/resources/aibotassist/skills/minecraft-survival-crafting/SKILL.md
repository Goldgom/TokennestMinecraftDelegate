---
name: minecraft-survival-crafting
title: 生存资源规划与合成加工
description: 生存模式背包清点、多级配方拆解、工作站查找与自制、熔炼/烟熏/高炉/酿造异步加工管理。
---

# 生存资源规划与合成加工指南

本技能用于生存模式下的物资清点、装备工具制备、建筑备料、多步合成拆解以及原版熔炼与药水酿造任务。

## 1. 库存盘点与配方查证
- **先看库存再算缺口**：调用 `inspect_inventory` 查看玩家当前物品数量与工具剩余耐久，不得假定玩家拥有未出现的材料。
- **查证真实配方**：
  - 原版及服务端注册配方调用 `query_recipes(item=...)`（若安装了 JEI，可配合 `query_jei` 查询多模组替代品与加工设备）。
  - 多级合成目标（如活塞、比较器、铁砧、成套装备或大批量建筑方块）先调用 `plan_resources(items=[{item,count}, ...])` 只读模拟递归合成树，一次性算出基础原材料缺口，向玩家清晰列出「已有材料 / 可直接合成中间品 / 仍缺原料」，并附带 `items` 物品清单卡片与关键配方的 `recipe` 3×3 合成表卡片以便玩家直观查看真实物品图标与摆法。

### AI 服务器机柜

要求搭建或修复 AI 服务器时，先用 `machine_blueprint(kind="ai_workstation")` 获取本服务器版本的部件、朝向、材料和端口坐标。检查场地和已有库存，按返回的 plan 预检后施工。对每台实际操作终端调用 `inspect_machine`；先处理 `workstation.differences`，再核对真实 FE、冷水和排热。只有 `ready_for_access` 为真才能报告当前模式可接入。红石信号、外观、方块放置数和能源立方自身的储能均不能证明机柜已收到电。算力是否足够运行指定模型还需独立检查。

## 2. 工作站与普通合成 (`craft_items`)
- 模式 1/2 内置 3×3 合成。困难模式 搭建独立的 3×3×3 执行单元，供电并接入服务器后可用 2×2，装入合成模块可用 3×3。缺少执行单元或网格不足时，生存假人可操作玩家附近可见、可触及且允许交互的工作台。
- 用高速数据线连接两端的数据接口，或在两端安装无线控制器。连接后的执行器交换端口可存放材料。预览 `plan_resources` 的 `executorMaterials` 是需要从端口或网络取用的数量，预览不会下单。相邻 ME 接口可以按需取料；相邻的 Create 仓储发报机（create:stock_ticker）可向已绑定的物流网络订货，收件打包机须对准交换端口。潜行空手右击端口查看收件地址。若 `craft_items` 或 `process_items` 返回 `waiting_delivery`，等待包裹到达后用相同参数继续，只有返回完成结果才能报告制成。
- **自制缺失工作站**：调用 `find_workstations` 检查附近公共可用设备；若附近无熔炉、高炉或烟熏炉，但玩家背包中有原木/圆石/铁锭等原料，可先合出所需工作站并合法放置，不得占用或读取他人私有容器物品。
- **分步稳妥合成**：按「基础材料 → 中间组件 → 最终成品」顺序调用 `craft_items`，每次核对返回结果后再进入下一步。

## 3. 逐 Tick 设备加工 (`process_items` + `get_task_status`)
- **支持设备与参数**：
  - `furnace` / `smoker` / `blast_furnace`：必填 `input`、`count` 及燃料 `fuel`（`minecraft:coal` 或 `minecraft:charcoal`）与 `fuel_count`。每份煤炭/木炭标准烧炼 8 个物品，按数量合理配给燃料避免浪费。
  - `brewing_stand`：单步药水酿造，传入 `ingredient` 与玩家背包中 1–3 个药水格位 `potion_slots`，消耗 1 份烈焰粉驱动。多步药水（如粗制的药水 → 效果药水 → 延长/增强/喷溅）须前一步完成后再提交下一步。
- **异步等待规范**：`process_items` 启动后返回 `task_id`，按原版真实游戏 tick 推进。使用 `get_task_status(task_id=..., wait_ticks=1200)` 阻塞等待（单次最多 60 秒），**严禁无延迟高频轮询**。玩家要求中止时调用 `cancel_task` 结算未消耗原料。

执行器物品交换端口可连接相邻仓储的可输入/输出面，包括 NeoForge 物品处理器、Fabric Transfer API、ME 接口和 Mekanism QIO 仪表板。通过 run_server_extension 调用 aibotassist:storage，list 分页查看可访问物品，count 查询普通物品及在途数量，withdraw 按物品 ID 取到玩家背包，deposit 按背包槽位存入并保留物品组件。Mekanism 物流运输管按自身提取与输送规则向交换端口配送，只有实际入库后才可直接使用。
