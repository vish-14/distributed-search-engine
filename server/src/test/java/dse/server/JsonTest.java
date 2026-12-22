package dse.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonTest {
    @Test void readsEveryType() {
        assertEquals(Map.of("a", Arrays.asList(1L, -2.5, true, false, null, "x"), "b", Map.of(), "c", List.of()),
                Json.parse(" {\"a\": [1, -2.5, true, false, null, \"x\"], \"b\": {}, \"c\": [ ]} "));
    }

    @Test void writesWhatItCanReadBack() {
        Object value = Map.of("text", "quote \" slash \\ line\n tab\t \u0001 é 😀 \ud800",
                "score", 0.1 + 0.2, "tiny", 1e-300, "big", Long.MAX_VALUE / 100, "list", List.of("a", List.of()));
        assertEquals(value, Json.parse(Json.write(value)));
    }

    @Test void readsEscapes() {
        assertEquals("é/\n", Json.parse("\"\\u00e9\\/\\n\""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "[1,]", "{\"a\"}", "\"open", "tru", "1 2", "\"\\x\"", "\"\\u12\"", "--1", "{a:1}"})
    void rejectsInvalidText(String text) {
        assertThrows(IllegalArgumentException.class, () -> Json.parse(text));
    }

    @Test void rejectsDeepNestingInsteadOfOverflowingTheStack() {
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[".repeat(100_000)));
    }
}
