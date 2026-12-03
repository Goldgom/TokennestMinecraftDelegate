---
name: minecraft-architecture
title: 建筑与立体空间营造
description: 规划 3D 建筑结构、固定原点坐标换算、volumes 体块造型与 blocks 细节精修、多材质调色盘及视觉复核。
---

# 建筑与立体空间营造指南

本技能用于房屋、塔楼、桥梁、城墙、庭院、地下基地及大型立体景观的设计、建造与修复。

## 1. 观察与固定坐标系契约
- **先观察再规划**：动手前调用 `observe_world` 获取本次请求的 `token`、玩家模式、库存、`blockPolicy` 黑名单以及固定建筑原点 `origin`。
- **世界轴与相对坐标**：`plan` 中所有 `x / y / z` 均相对固定 `origin`（`+X` 东、`+Y` 上、`+Z` 南），不随玩家后续走动或转头而偏移；严禁把 `+Z` 当成玩家正前方，需按观察返回的玩家朝向确定建筑正面（`facing`）。
- **周边地形核查**：建筑占地超出默认 9×5×9 观察范围时，先调用 `inspect_area` 检查坡度、水体、树木遮挡与地基落差，将查询坐标换算到固定 `origin` 后再铺设地基。

## 2. 方案选择：确定性模板 vs 自定义立体方案
- **快速标准结构 (`build_structure`)**：适合标准小屋 (`house`)、围墙 (`wall`)、桥梁 (`bridge`)、楼梯 (`stairs`)。务必传入 `palette`（`wall`、`floor`、`roof`、`frame`、`window`）使用不同材质组合，避免全屋单一木板或圆石。
- **自定义复杂建筑 (`preview_task` → `execute_task`)**：
  1. **体块先行 (`plan.volumes`)**：用 `box` 或 `ellipsoid` 生成地基、地板、承重柱框架、墙体与屋顶体块，后面的体积自动覆盖前面的体积（例如先用实心 `box` 砌外墙，再用 `minecraft:air` 盒体掏空室内空间）。
  2. **逐格精修 (`plan.blocks`)**：显式 `blocks` 最后覆盖体积，用于门、床、窗户、楼梯屋檐、台阶、灯具、家具及装饰方块。
  3. **保持 3D 立体感**：建筑应具备框架立柱、挑檐屋顶、采光窗与照明，不得把立体建筑需求降级为平面像素画或空心单色方盒。

## 3. 特殊方块与状态规范（`block[...]` / `state` / `nbt`）
- **内联状态写法**：方块状态直接写在 `block` 字符串方括号内，如 `"minecraft:oak_stairs[facing=east,half=bottom]"`、`"minecraft:oak_log[axis=y]"`（或填在 `state` 字段）。若玩家悬空飞行，参考 `observe_world` 返回的 `ground_offset_y` 直接贴地建造。
- **门与床**：门只提交下半格（`minecraft:oak_door[facing=south,half=lower]`），床只提交床脚格（`minecraft:red_bed[facing=north,part=foot]`），服务端会自动同批扩展另一半。
- **楼梯、活板门与原木**：为楼梯指定 `facing`（拾级而上的朝向）与 `half`（`bottom` / `top`）做正置屋顶或倒置挑檐；原木立柱/横梁指定 `axis=x/y/z`。
- **流体与容器**：`minecraft:water` / `minecraft:lava` 仅放源方块（生存消耗对应桶并返还空桶）；生存模式禁止在容器 `nbt` 中写入物品。
- **模式材料守则**：生存模式严格依据 `inspect_inventory` / `plan_resources` 选择已有或可合成材料，缺料时先合成或向玩家说明差额；严格遵守 `blockPolicy` 黑名单。

## 4. 预检、执行与外观校准
- 自定义方案先 `preview_task` 校验坐标、权限、保护区与材料消耗，通过后再 `execute_task`。
- 执行返回 `completed` 后，调用 `verify_result` 核验差异；若开启图片校准，结合 `capture_view`（或管理员的 `capture_fakeplayer` 换角度）检查屋顶、门窗朝向与悬空问题，发现瑕疵用 `repair_structure` 或局部 `execute_task` 修正。
- 若返回 `partial_possible`，必须重新 `observe_world` 核对现场，禁止盲目重复提交原方案。
