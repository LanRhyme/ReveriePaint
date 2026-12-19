"""Offline experiment only. Pass a libmypaint checkout path. Requires numpy and scipy."""
# SPDX-License-Identifier: GPL-3.0-or-later
import re
import sys
from pathlib import Path

import numpy as np
from scipy.ndimage import map_coordinates
from scipy.spatial import cKDTree


def read_array(name):
    source = (Path(sys.argv[1]) / 'helpers.c').read_text()
    data = source.split('static const float ' + name + '[', 1)[1].split(';', 1)[0]
    return np.array([float(v) for v in re.findall(r'-?\d+\.\d+', data)])


basis = np.stack([read_array(f'spectral_{c}_small') for c in 'rgb'])
project = read_array('T_MATRIX_SMALL').reshape(3, 10).T
a = np.array([[1., 1., 0.], [0., 1., 1.], [0., 1., 0.]])
b = 1 - a
t = np.arange(1, 4)[:, None, None] / 4


def spectrum(x):
    return (.001 + .999 * x) @ basis


def wgm(x, y, weight):
    mixed = spectrum(x) ** (1 - weight) * spectrum(y) ** weight
    return np.clip((mixed @ project - .001) / .999, 0, 1)


def show(label, rgb):
    print(label, np.rint(255 * rgb).astype(int).tolist())


# Synthetic blue, yellow, magenta and white. No measured paints or vendor data.
primaries = np.array([[.02, .16, .65], [.99, .88, .03], [.75, .02, .32], [.98, .98, .98]])
white = spectrum(np.ones(3))
reflectance = spectrum(primaries) / white
scatter = np.array([[1.], [1.], [1.], [4.]])
absorb = scatter * (1 - reflectance) ** 2 / (2 * reflectance)


def decode(c):
    weights = np.column_stack((c, np.maximum(0, 1 - c.sum(axis=1))))
    ratio = (weights @ absorb) / (weights @ scatter)
    r = 1 / (1 + ratio + np.sqrt(ratio * (ratio + 2)))
    return np.clip((r * white @ project - .001) / .999, 0, 1)


def grid(n):
    return np.indices((n, n, n)).reshape(3, -1).T / (n - 1)


def lookup(table, x):
    coords = x.T * (len(table) - 1)
    return np.stack([map_coordinates(channel, coords, order=1, mode='nearest')
                     for channel in table.transpose(3, 0, 1, 2)], axis=1)


def mix(x, y, weight, encode, render):
    u, v = encode(x), encode(y)
    return np.clip(render(u + weight * (v - u)) +
                   (1 - weight) * (x - render(u)) + weight * (y - render(v)), 0, 1)


if __name__ == '__main__':
    show('WGM', wgm(a, b, t))
    samples = grid(97)
    samples = samples[samples.sum(axis=1) <= 1]
    tree = cKDTree(decode(samples))

    def nearest(x):
        return samples[tree.query(x)[1]]

    show('Synthetic KM', np.stack([mix(a, b, w, nearest, decode) for w in t]))
    rng = np.random.default_rng(42)
    x, y = rng.integers(0, 256, (2, 50000, 3)) / 255
    weight = rng.random((len(x), 1))
    ref = mix(x, y, weight, nearest, decode)
    for size in (17, 33, 65):
        nodes = grid(size)
        tables = [np.rint(f(nodes) * 255).reshape(size, size, size, 3) / 255 for f in (nearest, decode)]

        def encode_lut(rgb):
            return lookup(tables[0], rgb)

        def render_lut(c):
            return lookup(tables[1], c)

        for label, encoder, renderer in [('encode', encode_lut, decode), ('decode', nearest, render_lut),
                                         ('both', encode_lut, render_lut)]:
            approx = mix(x, y, weight, encoder, renderer)
            errors = np.max(np.abs(approx - ref), axis=1) * 255
            print(size, label, 'p50/p95/p99/max', np.percentile(errors, [50, 95, 99, 100]).round(2))

        # Index by square roots of scattering fractions to resolve small pigment doses.
        def warp(c):
            return np.sqrt(c / (4 - 3 * np.minimum(c.sum(axis=1, keepdims=True), 1)))

        def unwarp(q):
            v = q ** 2
            total = v.sum(axis=1, keepdims=True)
            return v / (total + np.maximum(0, 1 - total) / 4)

        warped = np.rint(decode(unwarp(nodes)) * 255).reshape(size, size, size, 3) / 255

        def render_warped(c):
            return lookup(warped, warp(c))

        for label, encoder in [('warped decode', nearest), ('warped both', encode_lut)]:
            approx = mix(x, y, weight, encoder, render_warped)
            errors = np.max(np.abs(approx - ref), axis=1) * 255
            print(size, label, 'p50/p95/p99/max', np.percentile(errors, [50, 95, 99, 100]).round(2))

        encoded = np.rint(warp(nearest(nodes)) * 255).reshape(size, size, size, 3) / 255

        def encode_warped(rgb):
            return unwarp(lookup(encoded, rgb))

        approx = mix(x, y, weight, encode_warped, render_warped)
        errors = np.max(np.abs(approx - ref), axis=1) * 255
        print(size, 'warp both tables', np.percentile(errors, [50, 95, 99, 100]).round(2))
        if size == 33:
            show('33 LUT', np.stack([mix(a, b, w, encode_warped, render_warped) for w in t]))
            if len(sys.argv) > 2:
                np.rint(np.stack((encoded, warped)) * 255).astype('uint8').tofile(sys.argv[2])
