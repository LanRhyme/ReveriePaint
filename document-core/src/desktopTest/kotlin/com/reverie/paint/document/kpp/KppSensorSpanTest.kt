// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.kpp

import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.*

class KppSensorSpanTest {
    private val descending = "0,1;0.2,0.3;1,0;"

    private fun parse(xml: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(ByteArrayInputStream(xml.substringAfter("<!DOCTYPE params>").encodeToByteArray()))

    @Test fun selfClosingSingleSensorsKeepTheirAttributesWhenEditingOrAddingPressure() {
        val input = """<!DOCTYPE params> <params periodic="1" id="time" duration="720"/> """
        val time = KppSensors.Span(720, true)
        assertEquals(time, KppSensors.span(input, "time", 30))
        val edited = assertNotNull(KppSensors.setSensorCurve(input, "time", descending))
        assertEquals(1, parse(edited).getElementsByTagName("curve").length)
        assertEquals(time, KppSensors.span(edited, "time", 30))
        assertEquals(descending, KppSensors.sensorCurve(edited, "time"))
        val add = KppSensors.addSensor(input, "pressure")
        assertEquals(2, parse(add).getElementsByTagName("ChildSensor").length)
        assertEquals(listOf("time", "pressure"), KppSensors.sensorIds(add))
        assertEquals(time, KppSensors.span(add, "time", 30))
        assertEquals(KppSensors.LINEAR, KppSensors.sensorCurve(add, "time"))
    }

    @Test fun intervalFieldsBelongToTheirOwnChildEvenWhenAttributesPrecedeTheId() {
        val xml = """<params id="sensorslist">
            <ChildSensor length="169" periodic="0" id="fade" />
            <ChildSensor periodic="1" length="48" id="distance"><curve>$descending</curve></ChildSensor>
            <ChildSensor id="time" periodic="0" length="88"/>
        </params>"""
        assertEquals(KppSensors.Span(169, false), KppSensors.span(xml, "fade", 1000))
        assertEquals(KppSensors.Span(48, true), KppSensors.span(xml, "distance", 30))
        assertEquals(descending, KppSensors.sensorCurve(xml, "distance"))
        assertEquals(KppSensors.Span(30, false), KppSensors.span(xml, "time", 30))
        assertNull(KppSensors.span(xml, "pressure", 30))
        assertNull(KppSensors.span(xml.replace("169", "-1"), "fade", 1000))
        assertNull(KppSensors.span(xml.replace("169", "0"), "fade", 1000))
        assertNull(KppSensors.span(xml.replace("169", "12345678900"), "fade", 1000))
        assertNull(KppSensors.span(xml.replace("periodic=\"1\"", "periodic=\"9\""), "distance", 30))
    }

    @Test fun addingAndReorderingPreservesEachPeriodAndCurve() {
        val first = KppSensors.Span(188, false)
        val second = KppSensors.Span(10000, true)
        val fade = KppSensors.single("fade", descending, first)
        val combined = KppSensors.addSensor(fade, "time", span = second)
        val xml = KppSensors.moveFirst(combined, "time")
        assertEquals(2, parse(xml).getElementsByTagName("ChildSensor").length)
        assertEquals(listOf("time", "fade"), KppSensors.sensorIds(xml))
        assertEquals(first, KppSensors.span(xml, "fade", 1000))
        assertEquals(second, KppSensors.span(xml, "time", 30))
        assertEquals(descending, KppSensors.sensorCurve(xml, "fade"))
        assertTrue("""duration="10000"""" in xml)
        assertTrue("""length="188"""" in xml)
        assertFailsWith<IllegalArgumentException> { KppSensors.addSensor(xml, "speed", span = first) }
        assertFailsWith<IllegalArgumentException> { KppSensors.single("fade", span = KppSensors.Span(0, false)) }
    }
}
