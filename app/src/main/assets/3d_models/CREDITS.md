# 3D 资产开源许可与来源说明 (3D Model Credits & Licenses)

本项目内置的 3D 参考人偶与几何模型遵循开源及公共领域许可

## 1. 人体标准素模 (男 / 女)

- **模型来源**: Blender Studio 官方资产库 (Blender Studio Human Base Meshes - Male & Female Realistic)
- **项目主页**: https://download.blender.org/demo/asset-bundles/human-base-meshes/
- **资产许可**: Creative Commons Zero 1.0 Universal (CC0 1.0 Public Domain)
- **商用与修改**: 允许免版权、免署名用于商业及非商业用途，支持二次修改与格式转换
- **工程处理说明**: 由 ReveriePaint 团队进行解剖骨骼关节球心定位与无扭曲平滑蒙皮权重构建，专为速写起稿与动态人体透视参考设计
- **骨骼拓扑优化**: 经 `scripts/model/remove_redundant_head_bone.py` 移除颅骨内多余的悬浮骨骼点，将头部蒙皮权重统一归并至颈颌交界处 Head 关节，使头部在姿态旋转与骨骼编辑时作为单一定位轴心自然转折，消除颅内杂点与网格撕裂
- **关节校准** 通过 `scripts/model/refine_builtin_rigs.py` 分别校准男、女模型的肩、肘、腕、膝、踝轴心。手掌和手指跟随腕关节，左右腿在骨盆下方独立弯曲

## 2. Asaro 头部切面素模

- **模型来源**: Blender Studio 官方基础几何库 (Blender Studio Human Base Meshes - Head Planar)
- **项目主页**: https://download.blender.org/demo/asset-bundles/human-base-meshes/
- **资产许可**: Creative Commons Zero 1.0 Universal (CC0 1.0 Public Domain)
- **工程处理说明**: 经典 Asaro 头部空间折面与打光向导，帮助推敲头颈转折与明暗交界线

## 3. 3D 写实家猫素模

- **模型来源**: Meshy AI 生成并由用户与 ReveriePaint 团队二次精细拓扑与解剖校准
- **资产许可**: CC0 1.0 Public Domain / GPL-3.0-or-later 自由衍生
- **骨架** 沿用 UniRig 骨架及手工增补的腰部、左右前臂，共 43 个关节。双耳随头部转动，耳根与耳尖可分别调节，尾巴分为 8 段
- **蒙皮** 通过 `scripts/model/refine_builtin_rigs.py` 沿躯干、四肢和尾部曲线分配权重，结合 9 个内置姿态控制弯曲时的局部拉伸。保留原始网格、胡须和面部细节
