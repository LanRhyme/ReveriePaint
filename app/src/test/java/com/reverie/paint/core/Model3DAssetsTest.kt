// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.model.Mesh3D
import com.reverie.paint.model.SkinnedMesh3D
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class Model3DAssetsTest {
    @Test
    fun `drawing does not wait for parsing and export reuses the loaded model`() {
        val cache = Model3DAssets()
        val key = "file:model.glb"
        val model = SkinnedMesh3D(Mesh3D.createCube(), null, null, null)
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            assertTrue(cache.request(key))
            val reading = pool.submit<SkinnedMesh3D> {
                cache.load(key) {
                    started.countDown()
                    check(resume.await(5, TimeUnit.SECONDS))
                    model
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertNull(cache.peek(key))
            assertFalse(cache.request(key))
            val export = pool.submit<SkinnedMesh3D> { cache.load(key) { error("duplicate parse") } }
            resume.countDown()
            assertSame(model, reading.get(5, TimeUnit.SECONDS))
            assertSame(model, export.get(5, TimeUnit.SECONDS))
            assertSame(model, cache.peek(key))
            assertFalse(cache.request(key))
            assertNull(Model3DAssets().peek(key))
        } finally {
            resume.countDown()
            pool.shutdownNow()
        }
    }
}
