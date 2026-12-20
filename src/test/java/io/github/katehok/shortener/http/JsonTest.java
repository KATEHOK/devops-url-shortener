package io.github.katehok.shortener.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonTest {

    @Test
    void parsesFlatObject() {
        Map<String, Object> obj = Json.parseObject(" { \"url\" : \"https://a.b/c?d=1\", \"limit\": 5, \"x\": null,"
                + " \"t\": true, \"f\": false, \"d\": -1.5e2 } ");
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("url", "https://a.b/c?d=1");
        expected.put("limit", 5L);
        expected.put("x", null);
        expected.put("t", true);
        expected.put("f", false);
        expected.put("d", -150.0);
        assertEquals(expected, obj);
    }

    @Test
    void parsesEmptyObject() {
        assertEquals(Map.of(), Json.parseObject("{}"));
    }

    @Test
    void parsesEscapes() {
        assertEquals("a\"b\\c/d\n\t\u00e9", Json.parseObject("{\"s\":\"a\\\"b\\\\c\\/d\\n\\t\\u00e9\"}").get("s"));
    }

    @Test
    void parsesNestedValues() {
        Map<String, Object> obj = Json.parseObject("{\"l\":[1,\"x\",[],{\"k\":[true]}],\"o\":{}}");
        assertEquals(List.of(1L, "x", List.of(), Map.of("k", List.of(true))), obj.get("l"));
        assertEquals(Map.of(), obj.get("o"));
    }

    @Test
    void rejectsTooDeepNesting() {
        String src = "{\"a\":" + "[".repeat(40) + "]".repeat(40) + "}";
        assertThrows(IllegalArgumentException.class, () -> Json.parseObject(src));
    }

    @Test
    void keepsHugeIntegerAsDouble() {
        assertEquals(1e20, Json.parseObject("{\"n\":100000000000000000000}").get("n"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "{", "{\"a\"}", "{\"a\":}", "{\"a\":1,}", "{\"a\":1} x", "{a:1}",
        "{\"a\":\"b}", "{\"a\":[1,]}", "{\"a\":[1}", "{\"a\":{\"b\":1]}",
        "{\"a\":01}", "{\"a\":\"\\x\"}", "{\"a\":1,\"a\":2}",
        "{\"a\":\"\\u12\"}", "{\"a\":\"\t\"}", "{\"a\":tru}"})
    void rejectsBadInput(String src) {
        assertThrows(IllegalArgumentException.class, () -> Json.parseObject(src));
    }

    @Test
    void writesNestedValues() {
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("s", "q\"\\\n\r\t\u0001");
        obj.put("n", 7);
        obj.put("b", false);
        obj.put("z", null);
        obj.put("l", Arrays.asList(1, "x", Map.of("k", "v")));
        assertEquals("{\"s\":\"q\\\"\\\\\\n\\r\\t\\u0001\",\"n\":7,\"b\":false,\"z\":null,"
                + "\"l\":[1,\"x\",{\"k\":\"v\"}]}",
                Json.write(obj));
    }

    @Test
    void writtenStringParsesBack() {
        String txt = "Привет \"мир\" \\ \n";
        assertEquals(txt, Json.parseObject(Json.write(Map.of("t", txt))).get("t"));
    }

    @Test
    void rejectsUnknownType() {
        assertThrows(IllegalArgumentException.class, () -> Json.write(List.of(new Object())));
    }
}
