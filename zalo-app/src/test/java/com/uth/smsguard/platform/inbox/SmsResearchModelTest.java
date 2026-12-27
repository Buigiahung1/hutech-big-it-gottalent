package com.uth.smsguard.platform.inbox;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.util.zip.GZIPOutputStream;

public class SmsResearchModelTest {
    private SmsResearchModel actual() throws IOException {
        File dir = new File(System.getProperty("uth.assets", "src/main/assets"));
        return new SmsResearchModel(new FileInputStream(new File(dir, SmsResearchModel.ASSET_NAME)));
    }
    @Test public void malformedGzipClosesSource() {
        final boolean[] closed = {false};
        InputStream raw = new ByteArrayInputStream(new byte[]{1, 2, 3}) {
            @Override public void close() { closed[0] = true; }
        };
        assertThrows(IOException.class, () -> new SmsResearchModel(raw));
        assertTrue("Failed model open must close its asset stream", closed[0]);
    }
    @Test public void rejectsCorruptAndOversizedModel() throws IOException {
        for (int count : new int[]{0, 200001}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
                out.writeBytes("UTHSMS01"); out.writeInt(count);
            }
            assertThrows(IOException.class, () -> new SmsResearchModel(new ByteArrayInputStream(bytes.toByteArray())));
        }
    }
    @Test public void rejectsNullAndOversizedInput() throws IOException {
        SmsResearchModel model = actual();
        assertThrows(IllegalArgumentException.class, () -> model.score(null));
        assertThrows(IllegalArgumentException.class, () -> model.score("a".repeat(4097)));
    }
    @Test public void unknownFeaturesAbstain() throws IOException {
        SmsResearchModel model = actual();
        assertTrue(Double.isNaN(model.score("😀")));
        assertTrue(Double.isNaN(model.score("")));
    }
    @Test public void masksUnicodeDigitsBeforeScoring() throws IOException {
        assertEquals("OTP [NUMBER]", SmsResearchModel.prepare("OTP ١٢３4"));
        SmsResearchModel model = actual();
        assertEquals(model.score("mã OTP 123456"), model.score("mã OTP 987654"), 1e-12);
    }
    @Test public void actualAssetProducesFiniteScore() throws IOException {
        assertTrue(Double.isFinite(actual().score("Đừng gửi mã OTP cho ai")));
    }
}
