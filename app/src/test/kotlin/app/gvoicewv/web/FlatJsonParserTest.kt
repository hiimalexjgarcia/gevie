package app.gvoicewv.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FlatJsonParserTest {

    @Test
    fun `parses empty object with surrounding whitespace`() {
        assertEquals(emptyMap<String, Any?>(), FlatJsonParser.parseObject("  { \n\t }  "))
    }

    @Test
    fun `parses escaped strings unicode escapes booleans nulls and long integers`() {
        val raw = """
            {
              "text": "a\"b\\c\/d\b\f\n\r\t\u2022",
              "flag": true,
              "other": false,
              "empty": null,
              "count": -42,
              "big": 9000000000
            }
        """.trimIndent()

        val parsed = FlatJsonParser.parseObject(raw)!!
        assertEquals("a\"b\\c/d\b\u000C\n\r\t\u2022", parsed["text"])
        assertEquals(true, parsed["flag"])
        assertEquals(false, parsed["other"])
        assertNull(parsed["empty"])
        assertEquals(-42L, parsed["count"])
        assertEquals(9_000_000_000L, parsed["big"])
    }

    @Test
    fun `maps valid floats out-of-range integers and balanced nested values to null`() {
        val raw = """{"f":1.5,"exp":2e-3,"huge":9999999999999999999999,"obj":{"a":[1,"x}"]},"arr":[1,{"b":2}],"ok":"yes"}"""

        val parsed = FlatJsonParser.parseObject(raw)!!
        assertNull(parsed["f"])
        assertNull(parsed["exp"])
        assertNull(parsed["huge"])
        assertNull(parsed["obj"])
        assertNull(parsed["arr"])
        assertEquals("yes", parsed["ok"])
    }

    @Test
    fun `rejects non-objects trailing tokens control chars and malformed numbers`() {
        assertNull(FlatJsonParser.parseObject(""))
        assertNull(FlatJsonParser.parseObject("[]"))
        assertNull(FlatJsonParser.parseObject("""{"a":1} trailing"""))
        assertNull(FlatJsonParser.parseObject("{\"a\":\"line\nbreak\"}"))
        assertNull(FlatJsonParser.parseObject("""{"a":-}"""))
        assertNull(FlatJsonParser.parseObject("""{"a":1.}"""))
        assertNull(FlatJsonParser.parseObject("""{"a":1e}"""))
        assertNull(FlatJsonParser.parseObject("""{"a":{"unclosed":1}"""))
    }
}
