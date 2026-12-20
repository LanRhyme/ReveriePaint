# 猫猫资产备份

- `anime_cat.current.glb` 与应用内置的 43 关节版本相同。恢复时执行
  `cp scripts/model/asset_backup/anime_cat.current.glb app/src/main/assets/3d_models/anime_cat.glb`
- 重新拟合权重请按 [3D 骨骼文档第 14 节](../../../docs/architecture/3D-SKELETON.md) 提取原始输入。
  `prev30j` 和 `prev_spine_mid` 是早期实验资产，不适用于当前姿态表
- 重新生成/改造资产后请同时更新本备份，并在 commit 里写明改了什么、用 `Model3DTest`
  的"静止姿态零形变"契约(`world × inverseBind ≈ I`)与 `preview_cat_poses.py` 渲染核对过。
- 2026-10-27 `add_spine_mid.py`: 在 Spine 骨中点插入 `spine_mid`（关节索引追加到 29，既有
  `JOINTS_0` 索引全部不变），逆绑定矩阵 accessor 从 29 扩到 30，躯干权重按"到骨段距离"重新
  分配到 Hips/Spine/spine_mid/Chest 四根骨并做 12 轮网格平滑。核对结果：静止姿态逐顶点位移 0、
  `world × inverseBind` 误差 2.9e-7、权重和 1.0、同位置重复顶点的权重完全一致。
