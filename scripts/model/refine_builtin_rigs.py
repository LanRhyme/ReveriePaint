#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Refit ReveriePaint's three bundled skins in the GLB buffers (NumPy + SciPy).

Use the original assets from 7a50a289, see docs/architecture/3D-SKELETON.md.
The coordinates are landmarks on these particular meshes in bind space (+Y up, +Z forward, +X left).
No Blender import/export round trip.
"""
import argparse
import json
import struct
from pathlib import Path

import numpy as np
from scipy.optimize import minimize

from preview_cat_poses import PRESETS, Rig, load_glb, rot_m


def ramp(start, end, value):
    t = np.clip((value - start) / (end - start), 0, 1)
    return t * t * (3 - 2 * t)


class Skin:
    def __init__(self, rig):
        self.rig = rig
        self.xyz, self.first, self.inverse = np.unique(rig.P, axis=0, return_index=True, return_inverse=True)
        self.weights = np.zeros((len(self.xyz), len(rig.names)))
        self.weights[:, 0] = 1
        self.world = np.empty_like(rig.invbinds)
        for i in rig.order:
            p = rig.pj[i]
            self.world[i] = self.world[p] @ rig.locals[i] if p >= 0 else rig.locals[i]

    def pivot(self, name, x, y, z):
        self.world[self.rig.index[name], :3, 3] = (x, y, z)

    def blend(self, name, amount):
        self.weights *= 1 - amount[:, None]
        self.weights[:, self.rig.index[name]] += amount

    def edges(self):
        return np.unique(np.sort(self.inverse.ravel()[self.rig.edges], axis=1), axis=0)

    def smooth(self, region, passes):
        # Diffuse across *connected* vertices only. The hips can be nearer to the
        # forearm or tail than to the next ring of polygons on the same limb.
        edges = self.edges()
        src, dst = np.vstack([edges, edges[:, ::-1]]).T
        w = 1 / np.maximum(.006, np.linalg.norm(self.xyz[src] - self.xyz[dst], axis=1))
        total = np.bincount(src, w, minlength=len(self.xyz))
        amount = (region * (total > 0))[:, None]
        for _ in range(passes):
            out = np.zeros_like(self.weights)
            np.add.at(out, src, self.weights[dst] * w[:, None])
            self.weights += amount * (out / np.maximum(total[:, None], 1) - self.weights)

    def separate_limbs(self, bones, left, right, from_y, to_y):
        # Undo diffusion across the midline once the legs separate from the body.
        x, y, _ = self.xyz.T
        for suffix, other, side in ((left, right, 1), (right, left, -1)):
            amount = ramp(from_y, to_y, y) * ramp(0, -.027, side*x)
            for bone in bones:
                i = self.rig.index[bone + suffix]
                moved = self.weights[:, i] * amount
                self.weights[:, i] -= moved
                self.weights[:, self.rig.index[bone + other]] += moved

    def pack(self):
        # Weld for weighting only. Every copy along a UV/normal seam must deform identically.
        ids = np.argsort(-self.weights, axis=1, kind='stable')[:, :4].copy()
        w = np.take_along_axis(self.weights, ids, axis=1)
        w[w < 1e-4] = 0
        w /= w.sum(axis=1, keepdims=True)
        if 'tail_08' in self.rig.index:
            w = fit_cat_weights(self, ids, w)
        ids[w == 0] = 0
        rows = self.inverse.ravel()
        return ids[rows], w[rows]


def cat(s):
    x, y, z = s.xyz.T
    # Keep each spinal joint inside the trunk. Blend along the back, then up the neck.
    s.pivot('root', 0, .135, -.145)
    for name, height, depth, slope, width in (
        ('lumbar', .130, -.050, 0, .108),
        ('spine_01', .115, .075, 0, .123),
        ('spine_02', .110, .210, 0, .128),
        ('spine_03', .125, .340, 0, .116),
        ('spine_04', .180, .453, .25, .103),
        ('spine_05', .249, .521, .6, .110),
        ('spine_06', .304, .565, .8, .090),
        ('head', .353, .593, .6, .074),
    ):
        s.pivot(name, 0, height, depth)
        distance = z - depth + slope * (y - height)
        if name == 'head':
            # The detached eyes, whiskers and lower jaw belong to the skull.
            distance = np.maximum(distance, z - .596)
        s.blend(name, ramp(-width, width, distance))

    # A vertical local Y turns the face horizontally. Both ears inherit the skull.
    s.world[s.rig.index['head'], :3, :3] = np.eye(3)
    for side, sign in (('_L', 1), ('_R', -1)):
        s.rig.pj[s.rig.index['ear' + side]] = s.rig.index['head']
        s.pivot('ear' + side, sign * .088, .460, .645)
        s.pivot('ear_tip' + side, sign * .108, .515, .665)
        ear = ramp(.434, .492, y) * ramp(.032, .075, sign*x) * ramp(.722, .681, z)
        s.blend('ear' + side, ear)
        s.blend('ear_tip' + side, ear * ramp(.485, .550, y))

        # Gate at the rib cage / pelvis, then follow each leg independently.
        lateral = ramp(.004, .056, sign*x)
        front = lateral * ramp(.235, .344, z) * ramp(.553, .471, z)
        hind = lateral * ramp(.047, -.094, z)
        # Below the belly the legs are separate, including toes outside the shoulder line.
        lower = ramp(-.026, -.110, y)
        front += lower * ((sign*x > 0) * ramp(.235, .315, z) - front)
        hind += lower * ((sign*x > 0) * ramp(.047, -.055, z) - hind)

        dz = .013 if sign == 1 else 0
        s.pivot('scapula' + side, sign*.083, .145, .400)
        s.pivot('shoulder' + side, sign*.089, .026, .405)
        s.pivot('forearm' + side, sign*.083, -.125, .390)
        s.pivot('elbow' + side, sign*.080, -.426, .405)
        s.pivot('carpus' + side, sign*.085, -.505, .440 + dz)
        s.pivot('toe_front' + side, sign*.092, -.539, .482 + dz)
        s.blend('scapula' + side, front * ramp(.239, .036, y))
        s.blend('shoulder' + side, front * ramp(.121, -.070, y))
        s.blend('forearm' + side, front * ramp(-.040, -.213, y))
        s.blend('elbow' + side, front * ramp(-.372, -.480, y))
        s.blend('carpus' + side, front * ramp(-.460, -.547, y - .26*(z-.441)))
        s.blend('toe_front' + side, front * ramp(.443, .521, z - dz) * ramp(-.46, -.51, y))

        # The right hind paw is set farther back in the source mesh.
        dz = 0 if sign == 1 else -.098
        # Start the femur higher inside the pelvis to leave room for the tucked shin.
        s.pivot('hip' + side, sign*.067, .175, -.177)
        s.pivot('knee' + side, sign*.096, -.096, -.161 + dz*.18)
        s.pivot('hock' + side, sign*.081, -.356, -.315 + dz*.65)
        s.pivot('meta' + side, sign*.087, -.511, -.252 + dz)
        s.pivot('toe_hind' + side, sign*.092, -.542, -.214 + dz)
        # Keep the outer thigh on the femur when the lower leg folds underneath it.
        outer = ramp(.052, .129, sign*x) * ramp(-.188, -.089, z) * ramp(.033, -.042, z)
        s.blend('hip' + side, hind * ramp(.218, -.042, y - .031*outer))
        s.blend('knee' + side, hind * ramp(.013, -.240, y + .32*(z+.145-dz*.18) + .008*outer))
        s.blend('hock' + side, hind * ramp(-.264, -.446, y + .16*(z+.315-dz*.65)))
        s.blend('meta' + side, hind * ramp(-.461, -.551, y - .28*(z+.252-dz)))
        s.blend('toe_hind' + side, hind * ramp(-.252, -.176, z-dz) * ramp(-.46, -.51, y))

    # Keep pitch in the sagittal plane, especially for the hind feet whose old
    # oblique X axes rolled the soles outward when the hocks folded.
    for i, name in enumerate(s.rig.names):
        if name.startswith('ear') or name == 'head':
            continue
        axis = s.world[i, 1:3, 1]
        a, b = axis / np.linalg.norm(axis)
        s.world[i, :3, :3] = [[1, 0, 0], [0, a, -b], [0, b, a]]

    # Project onto the curved centreline. Z alone fails where the tip turns back up.
    line = np.array([[.188, -.239], [.149, -.325], [.073, -.401], [-.039, -.465],
                     [-.142, -.537], [-.188, -.638], [-.156, -.732], [-.098, -.770]])
    delta = np.diff(line, axis=0)
    length = np.linalg.norm(delta, axis=1)
    offsets = s.xyz[:, None, 1:] - line[:-1]
    t = np.clip((offsets * delta).sum(axis=2) / length**2, 0, 1)
    nearest = np.linalg.norm(offsets - t[:, :, None] * delta, axis=2).argmin(axis=1)
    arc = np.r_[0, np.cumsum(length)]
    along = arc[nearest] + t[np.arange(len(x)), nearest] * length[nearest]
    tip = nearest == len(length) - 1
    along[tip] = arc[-1] + (s.xyz[tip, 1:] - line[-1]) @ delta[-1] / length[-1]
    tail = ramp(.199, .307, -z) * ramp(.099, .046, abs(x)) * ramp(.064, .130, y - 1.30*(z+.30))
    for i, (height, depth) in enumerate(line):
        name = f'tail_{i+1:02}'
        s.pivot(name, 0, height, depth)
        s.blend(name, tail if i == 0 else tail * ramp(-.078, .078, along - arc[i]))

    s.smooth(.54 * ramp(-.33, -.19, y) * ramp(.32, .21, y) * ramp(-.42, -.29, z), 4)
    s.separate_limbs(('scapula', 'shoulder', 'forearm', 'hip', 'knee'), '_L', '_R', -.065, -.148)

    # Retain some pelvic influence on the haunch when the knee folds back.
    rump = .13 * ramp(-.12, -.245, z) * ramp(-.225, -.06, y)
    thigh = .14 * ramp(-.272, -.09, y) * ramp(-.016, -.105, z)
    for side in ('_L', '_R'):
        for bone, amount in (('hip', rump), ('knee', rump + thigh * (1 - rump))):
            i = s.rig.index[bone + side]
            move = s.weights[:, i] * amount
            s.weights[:, i] -= move
            s.weights[:, s.rig.index['root']] += move


def fit_cat_weights(s, joints, weights):
    """Minimize edge stretch across the nine presets without changing the four selected bones."""
    rig = s.rig
    points = s.xyz
    edges = s.edges()
    lengths = np.linalg.norm(points[edges[:, 0]] - points[edges[:, 1]], axis=1)
    # Preserve rigid islands and paw contacts. Cap the influence of short fur edges
    # without disconnecting them from the surrounding skin.
    movable = (weights[:, 1] > .001) & (points[:, 1] > -.47) & (points[:, 2] < .615)
    ids = np.flatnonzero(movable)
    valid = movable[edges].any(axis=1)
    a, b = edges[valid].T
    rest = lengths[valid]
    scale_length = np.maximum(.008, rest)

    # Precompute each candidate bone's deformation of each point. Changing one
    # weight transfers the same amount from the dominant influence (sum = 1).
    skin = np.empty((len(PRESETS), len(points), 4, 3))
    inverse = np.linalg.inv(s.world)
    for n, pose in enumerate(PRESETS.values()):
        if missing := pose.keys() - rig.index.keys():
            raise ValueError(f'Pose references missing bones: {missing}')
        bind = s.world.copy()
        for i in rig.order:
            pitch, yaw, roll = pose.get(rig.names[i], (0, 0, 0))
            if rig.pj[i] >= 0:
                bind[i] = bind[rig.pj[i]] @ inverse[rig.pj[i]] @ bind[i]
            bind[i] = bind[i] @ rot_m(yaw, 0, 1, 0) @ rot_m(pitch, 1, 0, 0) @ rot_m(roll, 0, 0, 1)
        transforms = (bind @ inverse)[joints]
        skin[n] = np.einsum('nkij,nj->nki', transforms[:, :, :3, :3], points) + transforms[:, :, :3, 3]
    delta = skin[:, ids, 1:] - skin[:, ids, :1]
    initial = np.einsum('pnkj,nk->pnj', skin, weights)
    q = initial.copy()
    gradient = np.zeros_like(q)

    def loss(dx):
        q[:, ids] = initial[:, ids] + np.einsum('pnkj,nk->pnj', delta, dx.reshape(-1, 3))
        vectors = q[:, a] - q[:, b]
        length = np.linalg.norm(vectors, axis=-1)
        ratio = 1 + (length - rest) / scale_length
        # Penalize stretching above 12%, allow more compression on the inside of a bend.
        error = np.maximum(ratio - 1.12, 0) + .45 * np.minimum(ratio - .78, 0)
        error += 4 * np.maximum(ratio - 1.50, 0)
        # Give the rare large stretches (over 50%) a steeper penalty.
        slope = np.select([ratio > 1.50, ratio > .78], [5., 1.], default=.45)
        scale = error * slope / (np.maximum(1e-7, length) * scale_length)
        edge_grad = vectors * scale[:, :, None]
        gradient.fill(0)
        np.add.at(gradient.transpose(1, 0, 2), a, edge_grad.transpose(1, 0, 2))
        np.add.at(gradient.transpose(1, 0, 2), b, -edge_grad.transpose(1, 0, 2))
        grad = np.einsum('pnkj,pnj->nk', delta, gradient[:, ids])
        return .5 * (error**2).sum() + dx @ dx, grad.ravel() + 2 * dx

    # Preserve nonnegative weights, including on the dominant bone if all
    # three other influences increase simultaneously.
    other = weights[ids, 1:]
    limit = np.minimum(.28, weights[ids, :1] / 3)
    # Keep weak secondary influences local and never introduce a fifth joint.
    upper = np.where(other > 0, np.minimum(limit, 3 * other + .075), 0)
    bounds = list(zip(-np.minimum(other, .28).ravel(), upper.ravel()))
    fit = minimize(loss, np.zeros(other.size), jac=True, method='L-BFGS-B', bounds=bounds,
                   options={'maxiter': 1600, 'ftol': 1e-7})
    if not fit.success or not np.isfinite(fit.fun) or fit.fun > loss(np.zeros(other.size))[0]:
        raise ValueError(f'Invalid weight fit: {fit.message}')
    weights[ids, 1:] += fit.x.reshape(-1, 3)
    weights[ids, 0] = 1 - weights[ids, 1:].sum(1)
    weights[weights < 1e-4] = 0
    return weights / weights.sum(axis=1, keepdims=True)


def human(s, boy):
    x, y, z = s.xyz.T
    s.pivot('Spine', 0, .152, -.037 if boy else -.002)
    s.pivot('Chest', 0, .337, -.033 if boy else .006)
    # Preserve the source partition at the axilla and groin, where a planar cut
    # can transfer vertices across very close surfaces.
    rig = s.rig
    source = np.zeros((len(rig.P), len(rig.names)))
    np.add.at(source, (np.arange(len(rig.P))[:, None], rig.J), rig.W)
    source = source[s.first]
    s.weights[:] = source
    for side, sign in (('.l', 1), ('.r', -1)):
        u = x * sign
        shoulder, elbow, wrist, knee, ankle = (
            ((.190, .441, -.061), (.288, .197, -.063), (.364, .011, -.005),
             (.127, -.430, -.074), (.171, -.785, -.108)) if boy else
            ((.162, .439, -.034), (.251, .192, -.055), (.333, .012, -.006),
             (.112, -.430, -.036), (.127, -.776, -.062))
        )
        for name, (px, py, pz) in zip(('upperarm', 'lowerarm', 'hand', 'calf', 'foot'),
                                     (shoulder, elbow, wrist, knee, ankle)):
            s.pivot(name + side, sign*px, py, pz)

        def redistribute(names, mid, end):
            cols = [rig.index[k+side] for k in names]
            mask = source[:, cols].sum(axis=1)
            s.weights[:, cols] = mask[:, None] * np.column_stack(((1-mid)*(1-end), mid*(1-end), end))

        # Follow the arm's diagonal so the wrist bends before the palm and fingers.
        redistribute(('upperarm', 'lowerarm', 'hand'),
                     ramp(-.092, .092, .40*(u-elbow[0]) + elbow[1]-y + .14*(z-elbow[2])),
                     ramp(-.045, .045, .36*(u-wrist[0]) + wrist[1]-y + .26*(z-wrist[2])))
        redistribute(('thigh', 'calf', 'foot'),
                     ramp(.111, -.111, y-knee[1]),
                     ramp(.064, -.051, y-ankle[1] - .28*(z-ankle[2])))
        thigh = rig.index['thigh'+side]
        cross = s.weights[:, thigh] * ramp(.030, -.028, u)
        s.weights[:, thigh] -= cross
        s.weights[:, rig.index['Hips']] += cross
    s.smooth(.45 * ramp(.56, .43, y) * ramp(.245, .173, abs(x)) * ramp(-.24, -.13, y), 2)
    s.separate_limbs(('thigh', 'calf'), '.l', '.r', -.066, -.140)
    s.blend('Head', ramp(.528, .569, y))


def write_skin(path, target, skin):
    js, blob = load_glb(path)
    blob = bytearray(blob)
    rig = skin.rig
    nodes = js['nodes']
    for i, node_id in enumerate(rig.joint_nodes):
        node = nodes[node_id]
        p = rig.pj[i]
        if p >= 0:
            parent = nodes[rig.joint_nodes[p]]
            if node_id not in parent.get('children', []):
                for old in nodes:
                    if node_id in old.get('children', []):
                        old['children'].remove(node_id)
                        if not old['children']:
                            del old['children']
                parent.setdefault('children', []).append(node_id)
        local = np.linalg.solve(skin.world[p], skin.world[i]) if p >= 0 else skin.world[i]
        for key in ('translation', 'rotation', 'scale'):
            node.pop(key, None)
        node['matrix'] = local.T.round(9).ravel().tolist()

    def replace(idx, data):
        a = js['accessors'][idx]
        view = js['bufferViews'][a['bufferView']]
        dtype = np.dtype({5121: 'u1', 5126: '<f4'}[a['componentType']])
        offset = view.get('byteOffset', 0) + a.get('byteOffset', 0)
        stride = view.get('byteStride', dtype.itemsize * data.shape[1])
        assert len(data) == a['count'] and stride >= dtype.itemsize * data.shape[1]
        np.ndarray(data.shape, dtype, blob, offset, (stride, dtype.itemsize))[:] = data

    attrs = js['meshes'][0]['primitives'][0]['attributes']
    ids, weights = skin.pack()
    replace(attrs['JOINTS_0'], ids)
    replace(attrs['WEIGHTS_0'], weights)
    replace(js['skins'][0]['inverseBindMatrices'], np.linalg.inv(skin.world).transpose(0, 2, 1).reshape(-1, 16))
    header = json.dumps(js, separators=(',', ':'), ensure_ascii=False).encode()
    header += b' ' * (-len(header) % 4)
    target.write_bytes(
        struct.pack('<4sII', b'glTF', 2, 28 + len(header) + len(blob))
        + struct.pack('<I4s', len(header), b'JSON') + header
        + struct.pack('<I4s', len(blob), b'BIN\0') + blob
    )
    result = Rig(target)
    assert np.array_equal(result.P, rig.P) and np.array_equal(result.IDX, rig.IDX)
    assert result.names == rig.names and result.pj == rig.pj
    assert np.all(result.W >= 0) and np.max(abs(result.W.sum(axis=1) - 1)) < 1e-6
    assert set(result.J[result.W > .35]) == set(range(len(rig.names)))
    error = np.max(abs(result.deformed({}) - rig.P))
    assert error < 1e-5, error
    print(f'{target}: {len(rig.names)} joints, max rest error {error:.2g}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True, help='original 7a50a289 model directory')
    parser.add_argument('--out', type=Path, default=Path('build/rig-review/next'))
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    for model in ('cat', 'boy', 'girl'):
        path = args.source / f'anime_{model}.glb'
        if path.resolve() == (args.out / path.name).resolve():
            raise ValueError('Use a separate output folder to preserve the original weights')
        skin = Skin(Rig(path))
        if model == 'cat':
            cat(skin)
        else:
            human(skin, model == 'boy')
        write_skin(path, args.out / path.name, skin)


if __name__ == '__main__':
    main()
