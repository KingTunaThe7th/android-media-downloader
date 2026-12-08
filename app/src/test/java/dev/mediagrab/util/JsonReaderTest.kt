package dev.mediagrab.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonReaderTest {

    @Test
    fun `reads nested objects and arrays`() {
        val root = JsonReader.objectOf(
            """{"items":[{"video":{"url":"https:\/\/cdn.test\/v.mp4","width":720}},{"video":null}],"count":2}""",
        )!!

        val first = root.arrayAt("items")!!.first().asObject()!!
        assertEquals("https://cdn.test/v.mp4", first.objectAt("video")!!.stringAt("url"))
        assertEquals(720.0, first.objectAt("video")!!.numberAt("width")!!, 0.0)
        assertEquals(2.0, root.numberAt("count")!!, 0.0)
        assertNull(first.objectAt("video")!!.stringAt("missing"))
    }

    @Test
    fun `decodes escapes including unicode and slashes`() {
        val root = JsonReader.objectOf("""{"a":"x\/y\u0026z\u00e9\"q"}""")!!
        assertEquals("x/y&z\u00e9\"q", root.stringAt("a"))
    }

    @Test
    fun `parses top-level arrays and literals`() {
        val list = JsonReader.parse("""[true,false,null,1.5,"s"]""") as List<*>
        assertEquals(5, list.size)
        assertEquals(true, list[0])
        assertNull(list[2])
        assertEquals(1.5, list[3])
    }

    @Test
    fun `malformed input throws so callers can fall back`() {
        val failed = runCatching { JsonReader.parse("""{"a":""") }.isFailure
        assertTrue("truncated JSON must not parse", failed)
    }
}
