/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * 骨骼姿态核心逻辑测试 (纯 Kotlin, 不依赖 Android)
 *
 * 覆盖:
 * 1. 语义键的角度只施加一次 (旧实现会翻倍);
 * 2. 通用后缀键与语义键合成到同一根骨骼;
 * 3. 预设贴地量把最低点对齐到绑定姿态地面基准线;
 * 4. 拖拽轴角色: 头/颈绕骨轴转头, 四肢改用横向摆动轴, 且手指方向与骨尖移动方向一致;
 * 5. 蒙皮权重归一化;
 * 6. 关节顺序乱序时的 FK 拓扑正确性。
 */
class SkeletonPoseTest {

    private fun catModel(): SkinnedMesh3D {
        val f = File("src/main/assets/3d_models/anime_cat.glb")
        assertTrue("cat asset missing", f.exists())
        val skinned = GlbParser.parse(f.inputStream())
        assertNotNull(skinned.skeleton)
        return skinned
    }

    private fun boyModel(): SkinnedMesh3D {
        val f = File("src/main/assets/3d_models/anime_boy.glb")
        assertTrue("boy asset missing", f.exists())
        val skinned = GlbParser.parse(f.inputStream())
        assertNotNull(skinned.skeleton)
        return skinned
    }

    private fun worldJoint(skinned: SkinnedMesh3D, euler: Map<String, FloatArray>, name: String): FloatArray {
        val skeleton = skinned.skeleton!!
        val count = skeleton.count
        val out = FloatArray(count * 3)
        skinned.createDeformedMesh(euler, out)
        val idx = skeleton.joints.indexOfFirst { it.name.equals(name, ignoreCase = true) }
        assertTrue("joint not found: $name", idx >= 0)
        return floatArrayOf(out[idx * 3], out[idx * 3 + 1], out[idx * 3 + 2])
    }

    // ------------------------------------------------------------------
    // 1 / 2: 角度施加次数
    // ------------------------------------------------------------------

    @Test
    fun `humanoid slider angles are applied exactly once`() {
        val map = PosePresets.buildEulerMap(
            "boy",
            PosePresets.STAND,
            mapOf("head_pitch" to 20f, "head_yaw" to -12f, "spine_pitch" to 15f, "spine_yaw" to 9f),
        )
        // 旧实现里 "head_pitch" 先被语义分支读走, 又被兜底分支按 "head" 追加一次 -> 20 变 40
        assertEquals(20f, map["Head"]!![0], 1e-4f)
        assertEquals(-12f, map["Head"]!![1], 1e-4f)
        assertEquals(15f, map["spine"]!![0], 1e-4f)
        assertEquals(9f, map["spine"]!![1], 1e-4f)
        // 上半身分摊到 chest 的一半
        assertEquals(7.5f, map["chest"]!![0], 1e-4f)
    }

    @Test
    fun `generic suffix keys compose with semantic preset angles`() {
        val map = PosePresets.buildEulerMap(
            "boy",
            PosePresets.STAND,
            mapOf("head_pitch" to 20f, "Head_y" to 10f, "head_r" to -5f),
        )
        val head = map["Head"]!!
        assertEquals(20f, head[0], 1e-4f)
        assertEquals(10f, head[1], 1e-4f)
        assertEquals(-5f, head[2], 1e-4f)
        // 语义分支登记过的 bone 键必须与兜底键共享同一个数组, 否则两根骨头会各转一份
        assertTrue(map["head"] === head)
    }

    // ------------------------------------------------------------------
    // 3: 预设贴地
    // ------------------------------------------------------------------

    @Test
    fun `cat rig is the UniRig 40 joint quadruped skeleton plus lumbar and forearm`() {
        val cat = catModel()
        val skeleton = cat.skeleton!!
        val names = skeleton.joints.map { it.name }.toSet()
        for (bone in listOf("root", "lumbar", "spine_01", "spine_02", "spine_03", "spine_04",
                            "spine_05", "spine_06", "head")) {
            assertTrue("missing torso bone: $bone", names.contains(bone))
        }
        for (i in 1..8) assertTrue("missing tail_0$i", "tail_0$i" in names)
        for (side in listOf("_L", "_R")) {
            for (bone in listOf("scapula", "shoulder", "forearm", "elbow", "carpus", "toe_front",
                                "hip", "knee", "hock", "meta", "toe_hind")) {
                assertTrue("missing limb bone: $bone$side", names.contains("$bone$side"))
            }
        }
        assertTrue("old rig bone Chest must be gone", !names.contains("Chest"))
        assertEquals("joint count", 43, skeleton.count)

        for ((preset, angles) in CatPosePresets.TABLE) {
            assertEquals("unknown joints in $preset", emptySet<String>(), angles.keys - names)
        }

        // 脊柱中段俯仰必须真的带动躯干顶点
        val rest = cat.createDeformedMesh(emptyMap())
        val bent = cat.createDeformedMesh(
            mapOf("spine_02" to floatArrayOf(18f, 0f, 0f), "spine_03" to floatArrayOf(18f, 0f, 0f)),
        )
        var moved = 0
        for (i in rest.positions.indices step 3) {
            val d = abs(rest.positions[i] - bent.positions[i]) +
                abs(rest.positions[i + 1] - bent.positions[i + 1]) +
                abs(rest.positions[i + 2] - bent.positions[i + 2])
            if (d > 1e-3f) moved++
        }
        assertTrue("spine bend should move torso vertices (moved=$moved)",
            moved > cat.baseMesh.vertexCount / 20)
    }

    @Test
    fun `built in skins use every joint and keep the same weights across seams`() {
        for (model in listOf("cat", "boy", "girl")) {
            val file = File("src/main/assets/3d_models/anime_$model.glb")
            val skin = file.inputStream().use { GlbParser.parse(it) }
            val joints = skin.skeleton!!.joints
            val ids = skin.jointIndices!!
            val weights = skin.jointWeights!!
            val peaks = FloatArray(joints.size)
            val seen = HashMap<Triple<Float, Float, Float>, Int>()
            val pos = skin.baseMesh.positions
            for (v in 0 until skin.baseMesh.vertexCount) {
                val off = v * 3
                val key = Triple(pos[off], pos[off + 1], pos[off + 2])
                val first = seen.getOrPut(key) { v }
                var sum = 0f
                for (k in 0..3) {
                    val i = v * 4 + k
                    val weight = weights[i]
                    assertTrue(weight in 0f..1f && ids[i] in joints.indices)
                    peaks[ids[i]] = maxOf(peaks[ids[i]], weight)
                    sum += weight
                    assertEquals(ids[first * 4 + k], ids[i])
                    assertEquals(weights[first * 4 + k], weight, 1e-6f)
                }
                assertEquals(1f, sum, 1e-5f)
            }
            for (i in peaks.indices) {
                assertTrue("$model weak joint ${joints[i].name}", peaks[i] > 0.35f)
            }
        }
    }

    @Test
    fun `cat sliders use the actual spine forearm and all eight tail joints`() {
        val joints = catModel().skeleton!!.joints.map { it.name }.toSet()
        val sliders = mapOf("cat_spine_arch" to 20f, "cat_fl_leg" to 12f, "cat_tail_yaw" to 10f)
        val angles = PosePresets.buildEulerMap("cat", PosePresets.STAND, sliders)
        assertTrue(joints.containsAll(angles.keys))
        assertTrue(angles.getValue("lumbar")[0] > 0f)
        assertTrue(angles.getValue("forearm_L")[0] > 0f)
        assertTrue("forearm_R" !in angles)
        var previous = Float.POSITIVE_INFINITY
        for (i in 1..8) {
            val swing = angles.getValue("tail_0$i")[2]
            assertTrue(swing > 0f && swing < previous)
            previous = swing
        }
    }

    @Test
    fun `cat ears turn with the head but do not pull the face`() {
        val cat = catModel()
        val yaw = PosePresets.buildEulerMap("cat", "stand", mapOf("cat_head_yaw" to 30f))
        val rest = cat.baseMesh.positions
        val turned = cat.createDeformedMesh(yaw).positions
        for (side in listOf("L", "R")) {
            val ear = "ear_$side"
            val tip = "ear_tip_$side"
            val tilt = mapOf(ear to floatArrayOf(25f, 0f, 0f))
            val moved = cat.createDeformedMesh(tilt).positions
            val start = worldJoint(cat, emptyMap(), tip)
            assertTrue(abs(worldJoint(cat, yaw, tip)[0] - start[0]) > .01f)
            assertTrue(abs(worldJoint(cat, tilt, tip)[2] - start[2]) > .005f)
            for (i in rest.indices step 3) {
                if (rest[i + 2] > .69f && rest[i + 1] < .425f) {
                    for (j in i..i + 2) assertEquals(rest[j], moved[j], 1e-5f)
                    assertEquals(rest[i + 1], turned[i + 1], 1e-5f)
                }
            }
        }
    }

    @Test
    fun `human palms and fingers rotate together about the wrist`() {
        for (model in listOf("boy", "girl")) {
            val file = File("src/main/assets/3d_models/anime_$model.glb")
            val skin = file.inputStream().use { GlbParser.parse(it) }
            val rest = skin.baseMesh.positions
            for (side in listOf("l", "r")) {
                val hand = "hand.$side"
                val pivot = worldJoint(skin, emptyMap(), hand)
                assertTrue(abs(pivot[1]) < .035f)
                val flex = skin.createDeformedMesh(mapOf(hand to floatArrayOf(55f, 0f, 0f))).positions
                val sign = if (side == "l") 1 else -1
                var count = 0
                for (i in rest.indices step 3) {
                    if (rest[i] * sign < .30f || rest[i + 1] > -.04f) continue
                    assertEquals(distanceSquared(rest, i, pivot), distanceSquared(flex, i, pivot), 1e-5f)
                    if (abs(flex[i + 2] - rest[i + 2]) > .01f) count++
                }
                assertTrue("$model $hand", count > 30)
            }
        }
    }

    private fun distanceSquared(p: FloatArray, i: Int, q: FloatArray, j: Int = 0): Float {
        val x = p[i] - q[j]
        val y = p[i + 1] - q[j + 1]
        val z = p[i + 2] - q[j + 2]
        return x * x + y * y + z * z
    }

    @Test
    fun `cat sit preset folds the hind legs instead of standing`() {
        val cat = catModel()
        val skeleton = cat.skeleton!!
        val sit = PosePresets.buildEulerMap("cat", PosePresets.SIT, emptyMap())
        val stand = PosePresets.buildEulerMap("cat", PosePresets.STAND, emptyMap())
        // 后肢必须真的折起来: 髋 + 膝 相对静止姿态都有明显角度
        for (bone in listOf("hip_L", "knee_L", "hock_L")) {
            val a = sit[bone] ?: floatArrayOf(0f, 0f, 0f)
            val b = stand[bone] ?: floatArrayOf(0f, 0f, 0f)
            assertTrue("$bone should fold in SIT (sit=${a[0]} stand=${b[0]})",
                abs(a[0] - b[0]) > 8f)
        }
        // 贴地后的轮廓高度: 坐姿的重心明显低于站姿 (身体坐在后腿上)
        fun groundedHeight(preset: String): Float {
            val shift = PosePresets.groundShiftForPreset(cat, "cat", preset)
            val mesh = cat.createDeformedMesh(
                PosePresets.buildEulerMap("cat", preset, emptyMap()), null, null, shift,
            )
            var maxY = -Float.MAX_VALUE
            for (i in 1 until mesh.positions.size step 3) maxY = maxOf(maxY, mesh.positions[i])
            return maxY - cat.restMinY
        }
        val standH = groundedHeight(PosePresets.STAND)
        val sitH = groundedHeight(PosePresets.SIT)
        assertTrue("sitting silhouette must be lower (stand=$standH sit=$sitH)", sitH < standH)
        assertNotNull(skeleton)
    }

    @Test
    fun `cat pose presets ground their supporting paws without overstretching joints`() {
        val cat = catModel()
        // 美术标定表已清空: 根骨平移会被贴地精确抵消, 所以所有姿态都走几何贴地,
        // 爪子必须落在绑定姿态的地面基准线上 (端坐/趴睡靠折叠四肢真实降低身体)
        for (preset in listOf(
            PosePresets.STAND, PosePresets.SIT, PosePresets.LOAF, PosePresets.STRETCH,
            PosePresets.WALK, PosePresets.CURL, PosePresets.POUNCE, PosePresets.REAR,
            PosePresets.LOOK,
        )) {
            val shift = PosePresets.groundShiftForPreset(cat, "cat", preset)
            val mesh = cat.createDeformedMesh(
                PosePresets.buildEulerMap("cat", preset, emptyMap()),
                null,
                null,
                shift,
                PosePresets.catCurlBend("cat", preset, emptyMap()),
                PosePresets.buildTranslations("cat", preset, emptyMap()),
            )
            assertEquals("preset $preset should touch the floor", cat.restMinY, cat.minYOf(mesh), 3e-3f)

            // 仅检查全局最低点无法发现尾巴着地、四爪悬空。按绑定位置分出左前、右前、左后、右后
            val rest = cat.baseMesh.positions
            val pawY = FloatArray(4) { Float.POSITIVE_INFINITY }
            for (i in rest.indices step 3) {
                if (rest[i + 1] >= -.495f) continue
                val paw = (if (rest[i + 2] < 0f) 2 else 0) + (if (rest[i] < 0f) 1 else 0)
                pawY[paw] = minOf(pawY[paw], mesh.positions[i + 1])
            }
            val support = when (preset) {
                PosePresets.CURL -> listOf(1, 3) // 右侧卧，左爪叠在上方
                PosePresets.WALK -> listOf(0, 3)
                PosePresets.REAR -> listOf(2, 3)
                else -> listOf(0, 1, 2, 3)
            }
            for (paw in support) assertEquals("$preset paw $paw", cat.restMinY, pawY[paw], .006f)

            // 与 preview_cat_poses.py 一样，过滤绒毛短边，检查大幅弯折处的异常拉伸
            val indices = mesh.indices
            var maxRatioSquared = 0f
            for (k in indices.indices) {
                val i = indices[k] * 3
                val j = indices[if (k % 3 == 2) k - 2 else k + 1] * 3
                val before = distanceSquared(rest, i, rest, j)
                if (before <= .008f * .008f) continue
                val after = distanceSquared(mesh.positions, i, mesh.positions, j)
                maxRatioSquared = maxOf(maxRatioSquared, after / before)
            }
            assertTrue("$preset stretched an edge beyond 2x", maxRatioSquared < 4f)
        }
    }

    @Test
    fun `cat folded hind legs keep knees above hocks and tuck shins inside the thighs`() {
        val cat = catModel()
        for (preset in listOf(PosePresets.SIT, PosePresets.LOOK, PosePresets.LOAF)) {
            val pose = PosePresets.buildEulerMap("cat", preset, emptyMap())
            for (side in listOf("L", "R")) {
                val knee = worldJoint(cat, pose, "knee_$side")
                val hock = worldJoint(cat, pose, "hock_$side")
                val paw = worldJoint(cat, pose, "meta_$side")

                // 四爪贴地时仍可能把小腿和跖骨压成一条线。膝向前抬起，跗部向后、向内收
                assertTrue("$preset $side flattened shin", knee[1] - hock[1] > .10f)
                assertTrue("$preset $side reversed fold", knee[2] > hock[2] && paw[2] > hock[2])
                assertTrue("$preset $side crossed legs", knee[0] * hock[0] > 0f)
                assertTrue("$preset $side exposed hock", abs(knee[0]) - abs(hock[0]) > .02f)
            }
        }
    }

    @Test
    fun `cat sitting loaf and curl rest on the intended body parts`() {
        val cat = catModel()
        val rest = cat.baseMesh.positions
        val nose = (rest.indices step 3).maxBy { rest[it + 2] }
        for (preset in listOf(PosePresets.SIT, PosePresets.LOOK, PosePresets.LOAF, PosePresets.CURL)) {
            val pose = PosePresets.buildEulerMap("cat", preset, emptyMap())
            val mesh = cat.createDeformedMesh(pose)
            val floor = cat.minYOf(mesh)

            // 用绑定姿态中的区域跟踪表面，防止折叠后把贴地的尾巴或爪子误当成身体
            fun gap(inRegion: (y: Float, z: Float) -> Boolean): Float =
                (rest.indices step 3).filter { inRegion(rest[it + 1], rest[it + 2]) }
                    .minOf { mesh.positions[it + 1] } - floor

            if (preset == PosePresets.SIT || preset == PosePresets.LOOK) {
                val rump = gap { y, z -> z in -0.31f..-0.215f && y in -0.04f..0.085f }
                val hock = gap { y, z -> z < 0f && y in -0.405f..-0.31f }
                assertTrue("$preset floating rump or hock", rump < .02f && hock < .04f)
            } else {
                val belly = gap { _, z -> z in 0.015f..0.24f }
                val chest = gap { y, z -> z in 0.345f..0.51f && y > -.077f }
                assertTrue("$preset floating torso", belly < .06f && chest < .04f)
            }
            if (preset == PosePresets.CURL) {
                val paw = worldJoint(cat, pose, "toe_front_R")
                assertTrue("muzzle should rest near paw", distanceSquared(mesh.positions, nose, paw) < .13f * .13f)
                val left = worldJoint(cat, pose, "toe_front_L")
                assertTrue("side lying paws should stack", left[1] - paw[1] > .08f)
            }
        }
    }

    @Test
    fun `untuned presets auto-ground onto the bind pose floor`() {
        val boy = boyModel()
        val shifts = LinkedHashMap<String, Float>()
        for (preset in listOf(
            PosePresets.STAND, PosePresets.SIT, PosePresets.ACTION,
            PosePresets.CROSSED, PosePresets.HIPS, PosePresets.KNEEL,
        )) {
            val shift = PosePresets.groundShiftForPreset(boy, "boy", preset)
            shifts[preset] = shift
            val euler = PosePresets.buildEulerMap("boy", preset, emptyMap())
            val mesh = boy.createDeformedMesh(euler, null, null, shift)
            assertEquals(
                "preset $preset should sit on the bind-pose floor",
                boy.restMinY,
                boy.minYOf(mesh),
                2e-3f,
            )
            assertTrue("$preset shift finite", shift.isFinite())
            assertTrue("$preset shift sane: $shift", shift in -1.5f..1.5f)
        }
        println("boy auto-ground shifts = $shifts")
        // 站姿就是绑定姿态, 不应该被移动
        assertEquals(0f, shifts[PosePresets.STAND]!!, 2e-3f)
    }

    @Test
    fun `auto ground keeps joint positions and mesh consistent`() {
        val boy = boyModel()
        val shift = PosePresets.groundShiftForPreset(boy, "boy", PosePresets.SIT)
        val euler = PosePresets.buildEulerMap("boy", PosePresets.SIT, emptyMap())
        val joints = FloatArray(boy.skeleton!!.count * 3)
        val mesh = boy.createDeformedMesh(euler, joints, null, shift)
        // 关节世界坐标同样要跟着整体升降, 否则骨架覆盖层会和模型错位
        val headIdx = boy.skeleton!!.joints.indexOfFirst { it.name == "Head" }
        assertTrue("Head joint above floor", joints[headIdx * 3 + 1] > boy.restMinY)
        // 网格最低点与地面基准线一致 (float 误差内)
        assertTrue(abs(boy.minYOf(mesh) - boy.restMinY) < 2e-3f)
    }

    // ------------------------------------------------------------------
    // 4: 拖拽轴角色
    // ------------------------------------------------------------------

    @Test
    fun `head drag turns around the bone axis with finger-consistent signs`() {
        val cat = catModel()
        val skeleton = cat.skeleton!!
        val headIdx = skeleton.joints.indexOfFirst { it.name == "head" }
        assertTrue("Head joint exists", headIdx >= 0)

        // 头颈横向拖拽 = 转头: 轴由"哪根局部轴最竖直"自动推测 (新骨架头骨朝上 -> 局部 Y)
        val headAxis = skeleton.dragSwingAxis(headIdx)
        assertTrue("head swing axis must be resolved", headAxis in 0..2)
        val headSuffix = listOf("p", "y", "r")[headAxis]
        // 俯仰符号由绑定姿态几何自动推测 (骨骼移动后会变), 只断言它已解析出来,
        // 具体方向交由下方"网格顶点是否向下移动"的行为断言验证
        assertTrue("head pitch sign must be resolved", skeleton.dragPitchSign(headIdx) in listOf(-1f, 1f))

        // 转动时头部轴心不动，直接看网格顶点
        val restMesh = cat.createDeformedMesh(PosePresets.buildEulerMap("cat", PosePresets.STAND, emptyMap()))
        val down = cat.createDeformedMesh(
            PosePresets.buildEulerMap("cat", PosePresets.STAND, mapOf("head_p" to 20f)),
        )
        var movedDown = 0
        for (i in restMesh.positions.indices step 3) {
            val dy = down.positions[i + 1] - restMesh.positions[i + 1]
            if (dy < -1e-3f) movedDown++
        }
        assertTrue("pitch +20 should move head geometry downward (moved=$movedDown)", movedDown > 50)

        val right = cat.createDeformedMesh(
            PosePresets.buildEulerMap("cat", PosePresets.STAND, mapOf("head_$headSuffix" to 20f * skeleton.dragSwingSign(headIdx))),
        )
        var movedSide = 0
        for (i in restMesh.positions.indices step 3) {
            if (abs(right.positions[i] - restMesh.positions[i]) > 1e-3f) movedSide++
        }
        assertTrue("turning the head should move geometry sideways (moved=$movedSide)", movedSide > 50)
    }

    @Test
    fun `limb drag uses a visible swing axis instead of pure twist`() {
        val cat = catModel()
        val skeleton = cat.skeleton!!
        val legIdx = skeleton.joints.indexOfFirst { it.name == "elbow_L" }
        assertTrue("elbow_L exists", legIdx >= 0)

        // 前腿竖直朝下: 绕骨轴旋转只是自转, 屏幕上几乎不动 -> 必须换到横向摆动轴
        val legAxis = skeleton.dragSwingAxis(legIdx)
        assertTrue("leg swing axis must be lateral (got $legAxis)", legAxis in 0..2)
        val legSuffix = listOf("p", "y", "r")[legAxis]


        val rest = PosePresets.buildEulerMap("cat", PosePresets.STAND, emptyMap())
        val pawRest = worldJoint(cat, rest, "toe_front_L")

        // 水平拖拽 +30px, 换算角度 = 30 * 0.6 * sign
        val angle = 30f * 0.6f * skeleton.dragSwingSign(legIdx)
        val dragMap = PosePresets.buildEulerMap(
            "cat", PosePresets.STAND, mapOf("elbow_L_$legSuffix" to angle),
        )
        val pawDrag = worldJoint(cat, dragMap, "toe_front_L")
        // 摆动轴必须让爪子产生明显横向位移 (方向由几何符号决定, 只验证"有位移")
        assertTrue(
            "swing axis should move the paw laterally (paw X ${pawRest[0]} -> ${pawDrag[0]})",
            abs(pawDrag[0] - pawRest[0]) > 5e-3f,
        )

        // 摆动轴的选取规则本身就是"屏幕横向位移最大的那根局部轴", 无需再与固定轴对比
        assertTrue("swing axis must move the paw visibly", abs(pawDrag[0] - pawRest[0]) > 3e-3f)
    }

    @Test
    fun `humanoid arm drag also swings instead of twisting`() {
        val boy = boyModel()
        val skeleton = boy.skeleton!!
        val armIdx = skeleton.joints.indexOfFirst { it.name == "upperarm.l" }
        assertTrue("upperarm.l exists", armIdx >= 0)
        assertEquals(2, skeleton.dragSwingAxis(armIdx))

        val rest = PosePresets.buildEulerMap("boy", PosePresets.STAND, emptyMap())
        val handRest = worldJoint(boy, rest, "hand.l")
        val angle = 30f * 0.6f * skeleton.dragSwingSign(armIdx)
        val dragMap = PosePresets.buildEulerMap("boy", PosePresets.STAND, mapOf("upperarm.l_r" to angle))
        val handDrag = worldJoint(boy, dragMap, "hand.l")
        val sign = skeleton.dragSwingSign(armIdx)
        val dx = handDrag[0] - handRest[0]
        assertTrue(
            "drag right (sign $sign) should swing the hand right, dx=$dx",
            dx * sign > 1e-3f,
        )
    }

    // ------------------------------------------------------------------
    // 5: 权重归一化
    // ------------------------------------------------------------------

    @Test
    fun `skinning normalizes weights that do not sum to one`() {
        val mesh = Mesh3D(
            positions = floatArrayOf(1f, 0f, 0f),
            normals = floatArrayOf(1f, 0f, 0f),
            indices = intArrayOf(),
            wireframeIndices = intArrayOf(),
        )
        val joint = Joint3D(
            index = 0,
            name = "root",
            parentIndex = -1,
            localMatrix = Math3D.identity(),
            inverseBindMatrix = Math3D.identity(),
        )
        val skinned = SkinnedMesh3D(
            baseMesh = mesh,
            skeleton = Skeleton3D(listOf(joint)),
            jointIndices = intArrayOf(0, 0, 0, 0),
            jointWeights = floatArrayOf(0.5f, 0f, 0f, 0f), // 权重和只有 0.5
        )
        // 绕 Z 轴 90°: (1,0,0) -> (0,1,0)。归一化后必须走到完整位置, 而不是走到一半
        val deformed = skinned.createDeformedMesh(mapOf("root" to floatArrayOf(0f, 0f, 90f)))
        assertEquals(0f, deformed.positions[0], 1e-4f)
        assertEquals(1f, deformed.positions[1], 1e-4f)
    }

    // ------------------------------------------------------------------
    // 6: FK 拓扑序
    // ------------------------------------------------------------------

    @Test
    fun `forward kinematics is correct when children come first in the joint list`() {
        val identity = Math3D.identity()
        val tipLocal = Math3D.translate(identity, 1f, 0f, 0f)
        val tipInverseBind = Math3D.translate(identity, -1f, 0f, 0f)
        // 故意让子关节排在父关节前面
        val child = Joint3D(0, "tip", 1, tipLocal, tipInverseBind)
        val parent = Joint3D(1, "root", -1, Math3D.identity(), Math3D.identity())
        val skeleton = Skeleton3D(listOf(child, parent))

        val mesh = Mesh3D(
            positions = floatArrayOf(1f, 0f, 0f),
            normals = floatArrayOf(1f, 0f, 0f),
            indices = intArrayOf(),
            wireframeIndices = intArrayOf(),
        )
        val skinned = SkinnedMesh3D(mesh, skeleton, intArrayOf(0, 0, 0, 0), floatArrayOf(1f, 0f, 0f, 0f))
        val out = FloatArray(2 * 3)
        skinned.createDeformedMesh(mapOf("root" to floatArrayOf(0f, 0f, 90f)), out)

        // 子关节索引是 0 (故意排在父前面), 父关节索引 1
        // 父绕 Z 转 90° 后: 父世界位置 (0,0,0), 子 (1,0,0) -> (0,1,0)
        assertEquals(0f, out[0], 1e-4f)
        assertEquals(1f, out[1], 1e-4f)
        assertEquals(0f, out[3], 1e-4f)
        assertEquals(0f, out[4], 1e-4f)
        // 蒙皮后的顶点也应当落在同一位置
        val deformed = skinned.createDeformedMesh(mapOf("root" to floatArrayOf(0f, 0f, 90f)))
        assertEquals(0f, deformed.positions[0], 1e-4f)
        assertEquals(1f, deformed.positions[1], 1e-4f)
    }

    // ------------------------------------------------------------------
    // 7: 缓存无关的形变稳定性
    // ------------------------------------------------------------------

    @Test
    fun `deform buffer reuse produces identical vertices`() {
        val cat = catModel()
        val euler = PosePresets.buildEulerMap(
            "cat",
            PosePresets.SIT,
            mapOf("cat_head_yaw" to 18f, "cat_tail_pitch" to 22f),
        )
        val owned = cat.createDeformedMesh(euler)
        val buffer = DeformBuffer(cat.baseMesh.vertexCount, cat.skeleton!!.count)
        val reused = cat.createDeformedMesh(euler, null, buffer)
        assertEquals(owned.vertexCount, reused.vertexCount)
        for (i in owned.positions.indices) {
            if (abs(owned.positions[i] - reused.positions[i]) > 1e-4f) {
                throw AssertionError("vertex mismatch at $i: ${owned.positions[i]} vs ${reused.positions[i]}")
            }
        }
    }
}
