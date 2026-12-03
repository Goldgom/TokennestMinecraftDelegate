---
name: minecraft-commands-fakeplayer
title: 指令协作与假人远程作业
description: 区分普通批量命令与 OP 高级指令语法、实时坐标与建造原点换算、利用服务器机器人假人操作未适配模组方块/工具及多角度远程取景。
---

# 指令协作与假人远程作业指南

普通玩家可用 `interact_block(x,y,z,face?,slot?,executor_tool?,sneak?)` 在当前位置右键可见、可触及的方块。省略物品参数使用空手。困难模式 通过 executor_tool 选择已连接执行单元中的工具；普通材料可用 slot 选择玩家背包槽位。用 `inspect_machine` 复核方块状态。

本技能用于原版/模组命令执行、游戏规则调整、安全的机器 `/data` 读写，以及利用 AI 服务器自带的机器人假人完成远程作业、未直接适配模组的世界内交互与多角度远程取景。

## 1. 普通命令 (`run_commands`) vs 管理员高级命令 (`run_advanced_command`)
- **前置观察契约**：无论使用哪类命令工具，执行前都必须先调用 `observe_world` 获取最新有效的 `token`；不要把命令塞进建筑方案充数。
- 玩家要求建造、拆除或修复结构时，使用 `execute_task` 的方块方案或 `build_structure`、`repair_structure` 让施工无人机前往现场。仅在玩家明确要求执行原版命令时使用下述命令工具。
- **普通允许命令 (`run_commands`)**：适合批量执行玩家权限内的常规原版命令（最多 64 条，如 `time`、`weather`、`gamerule`、`tp`、`fill`、`clone` 等受控命令），遵循服务端命令白名单/黑名单策略。
- **管理员高级命令 (`run_advanced_command`)**：当玩家拥有实际作弊/OP 权限且需要 `execute`、`data`、`scoreboard` 或第三方模组专属管理指令时：
  1. 先调用 `command_help(root="...")` 查询当前服务端注册的真实命令树语法，杜绝拼错版本参数。
  2. **坐标基准关键区别**：命令中的相对坐标 `~ ~ ~` 相对**命令执行瞬间的实时位置**，而 `execute_task` 建筑方案相对**固定 `origin`**！涉及空间位置的操作务必优先使用明确的绝对整数坐标。
  3. 使用 `/data merge` 或 `/data modify` 调整方块实体前，先用 `inspect_machine` 或 `/data get` 读取现有 NBT 结构，只改动目标字段，防止清空无关槽位或机器内部状态。
  4. 向玩家提供常用命令或回报关键建筑/机器/路标坐标时，主动附带 `command` 快捷命令卡与 `tp` 坐标传送卡，方便玩家在聊天面板一键执行或传送。

## 2. AI 服务器自带假人操控 (`fakeplayer_control`) 与远程取景 (`capture_fakeplayer`)
- **权限与模式边界**：
  - 仅限单人存档所有者或服务器 OP2 控制自己名下唯一的机器人假人（全服上限 8 个，不赋予假人 OP 权限，禁止攻击真实玩家，遵守领地保护与 `blockPolicy`）。
  - 创造模式直接执行；生存模式 1–2 中 `equip` / `use_block` / `break` / `attack` 会触发玩家游戏内授权确认；生存困难模式 严格/训练模式下（未携带创造便携终端）机器人以生存模式作业。先在已连接的执行单元装工具，普通材料取自玩家背包，按实际使用消耗数量或耐久；远程操作同样需要玩家授权。
- **标准控制闭环**：
  - `spawn` / `teleport` 使用绝对脚部坐标（跨维度需先 `remove` 再在目标维度 `spawn`）；未加载区块须显式指定 `load_chunks=true`。
  - `move` 的 `dx / dy / dz` 为每 tick 世界轴位移（模长 `<= 0.4`，`ticks=1..200`），受真实碰撞体积阻挡；移动或交互后务必调用 `action="status"` 核对实际到达坐标、眼睛高度 `eye_y` 与手持物。
  - `use_block` / `break` 要求目标方块位于假人眼睛 6 格可达范围内且指定 `face` 视线无遮挡，必要时先 `equip` 装备物品或 `sneak(enabled=true)` 潜行交互（例如对容器面放置漏斗/红石元件）。
- **用假人操作没有直接适配兼容的模组（通用世界交互兜底）**：
  - 当 `list_extensions` 中没有该模组的直接扩展操作，且纯 `execute_task` / 命令无法触发模组真实玩家交互钩子时，可用服务器自带假人完成世界内操作：
    - 常见适用操作：用模组扳手、配置器、魔杖、螺丝刀、连接器或空手（`minecraft:air`）对机器/管道/线缆的指定 `face` 右键或潜行右键旋转、拆装、切换端口模式或启停；右键激活多方块结构、祭坛、仪式台或基座；向支持世界内点击的方块存取物品；通过真实 `useItemOn` / `destroyBlock` 放置或破坏需初始化/特殊掉落的模组方块；对 6 格内可见的非玩家模组实体执行 `attack`。
    - **推荐操作步骤**：
      1. 先用 `inspect_machine` 确认目标方块绝对整数坐标与当前状态，用 `query_registry(kind="items", query="...")` 查实所需模组工具/物品注册 ID（空手交互可 `equip(item="minecraft:air")`）。
      2. 在目标方块待点击 `face` 外侧 1–3 格的无遮挡空气位置 `spawn` 或 `teleport`（注意脚部 `y` 与眼睛 `eye_y ≈ y + 1.62`，确保眼睛到目标面中心距离 `<= 6` 且不被相邻方块遮挡），可用 `status` 确认实际坐标。
      3. 调用 `equip` 装备查实的物品；若模组工具依赖潜行触发（如扳手拆机/翻转、管道配置切换、对容器贴面放置），先调用 `sneak(enabled=true)`，操作结束后及时 `sneak(enabled=false)` 或 `stop`。
      4. 调用 `use_block(x, y, z, face=...)`（或 `break` / `attack`），检查返回的 `interaction_result`（`SUCCESS` / `CONSUME` / `CONSUME_PARTIAL` 通常表示触发交互，`PASS` / `FAIL` 说明未生效或模组忽略）。
      5. **强制实地核验与清理**：绝不凭单次调用默认成功，必须调用 `inspect_machine` 或 `observe_world` 核实方块朝向、状态、NBT 或库存是否真实变化；单次任务结束后若无需继续驻留，调用 `remove` 清理假人。
    - **技术边界（务必如实告知）**：假人无法打开或点击模组 GUI 弹窗按钮（`openMenu` 返回空）；无法对空气右键使用物品；`equip` 在严格模式选择真实物品，保留其耐久、充能和绑定信息；创造假人使用基础物品堆；部分模组或领地保护插件会主动拦截 FakePlayer。遇以上情况时明确说明限制，并给出玩家手动操作步骤。
- **多视角离屏渲染 (`capture_fakeplayer`)**：
  - 当真实玩家视野被遮挡、距离过远或需要绕到大型建筑背面/高空俯视复核外观时，无需麻烦玩家跑图，直接指定眼睛坐标 `x / y / z` 与注视点 `target_x / target_y / target_z` 调用 `capture_fakeplayer`。
  - 注意该工具基于服务端方块快照在客户端离屏渲染真实方块模型：与 `capture_view` / `capture_map` 共享每轮 3 张图片预算，不包含生物实体、动态方块实体动画与光影，阅读返回中的 `unsupported_dynamic_blocks` 与 `failed_models` 计数，客观说明观察范围。
