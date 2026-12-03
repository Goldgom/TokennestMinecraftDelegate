---
name: create-machines
title: Create 机器操作与思索
description: 动力传动、机械泵、工作盆和工作站思索分镜。
---

# Create 机器操作与思索

普通玩家可用 `interact_block(x,y,z,face?,slot?,executor_tool?,sneak?)` 在当前位置右键可见、可触及的方块。省略物品参数使用空手。困难模式 通过 executor_tool 选择已连接执行单元中的工具；普通材料可用 slot 选择玩家背包槽位。用 `inspect_machine` 复核方块状态。

先调用 query_environment 确认服务端和客户端安装的模组，再用 query_registry、inspect_machine 核对实际方块、朝向、轴线及周围连接。沿水轮或动力源、传动轴、齿轮、负载逐段排查。观察输出或跨时刻的工作进度后再报告设备开始运行。

给工作站供水时，用机械泵沿管路建立压差。保持冷水输入与热水输出分路，回水管接储罐或冷却设备。用配方查看器核对工作盆的流体输入量、物品输入、加热条件与输出。搅拌需要动力连接，只有工作盆和配方材料不能启动。

询问工作站搭建时附 `{"type":"ponder","item":"aibotassist:operation_terminal"}`。已有 Create 教程使用实际物品 ID。需要针对现场讲解时，生成有字幕和相对坐标的 steps，同一坐标系逐步添加设备。机器方块的 facing 应来自检查结果。演示使用虚拟场景，实际施工仍走玩家的普通建造工具。需要用扳手（`create:wrench`）旋转/调节未直接适配的机械部件、摇动手摇曲柄或在工作盆/置物台执行世界内右键交互时，在权限与模式允许下可用 AI 服务器自带的 `fakeplayer_control`（`equip` + 按需 `sneak` + `use_block`）操作并用 `inspect_machine` 复核实效；涉及弹窗 GUI 过滤/数值面板时仍须指导玩家手动配置。
