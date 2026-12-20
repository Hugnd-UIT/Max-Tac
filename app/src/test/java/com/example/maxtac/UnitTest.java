package com.example.maxtac;

import com.example.maxtac.utils.Keyword;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UnitTest {

    @Test
    public void clean() {
        assertEquals("cứu huyền", Keyword.clean("  Cứu   Huyền!! "));
        assertEquals("mọi người ơi cứu tôi", Keyword.clean("Mọi người ơi, cứu tôi?"));
    }

    @Test
    public void flat() {
        assertEquals("cuu toi voi di", Keyword.flat("Cứu tôi với đi!"));
    }

    @Test
    public void split() {
        List<String> list = Keyword.split("Cứu Huyền, cứu tôi; Mở Cửa");
        assertEquals(Arrays.asList("cứu huyền", "cứu tôi", "mở cửa"), list);
    }

    @Test
    public void grammar() {
        String json = Keyword.grammar(Collections.singletonList("Cứu Huyền"));
        assertTrue(json.contains("\"cứu huyền\""));
        assertTrue(json.contains("\"[unk]\""));
    }

    @Test
    public void match() {
        List<String> targets = Collections.singletonList("cứu huyền");
        assertNull(Keyword.match("{\"text\":\"cứu\"}", targets));
        assertNull(Keyword.match("{\"text\":\"[unk]\"}", targets));
        assertNull(Keyword.match("{\"text\":\"xin chào mọi người\"}", targets));
        assertEquals("cứu huyền", Keyword.match("{\"text\":\"ơi cứu huyền với\"}", targets));
        assertEquals("cứu huyền", Keyword.match("{\"text\":\"cửu huyên\"}", targets));
        assertEquals("cứu huyền", Keyword.match("{\"partial\":\"cứu huyền\"}", targets));
        assertEquals("cứu huyền", Keyword.match("ƠI CỨU HUYỀN VỚI", targets));
        assertEquals("cứu huyền", Keyword.match("mọi người ơi cứu với huyền", targets));
        assertEquals("cứu tôi", Keyword.match("mọi người ơi cứu với tôi", Collections.singletonList("cứu tôi")));
    }

    @Test
    public void detect() {
        List<String> targets = Collections.singletonList("cứu huyền");
        assertEquals("cứu huyền", Keyword.detect("cứu giúp huyền với", targets));
        assertEquals("cứu với", Keyword.detect("anh ơi cứu với", targets));
        assertEquals("biến thái", Keyword.detect("tránh ra tên biến thái", targets));
        assertNull(Keyword.detect("bạn ấy thả tim ra đây", targets));
    }
}
