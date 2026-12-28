package io.github.aadityauniyal.rearview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DotEnvTest {

    @TempDir
    Path dir;

    @Test
    void readsNameValueLinesAndLetsTheRealEnvironmentWin() throws IOException {
        Path file = dir.resolve(".env");
        Files.writeString(file, "# the master key\n\nexport REARVIEW_MASTER_KEY=\"abc=\"\nPORT = 8080\nNAME='x y'\n",
                StandardCharsets.UTF_8);
        Map<String, String> merged = DotEnv.withFile(Map.of("PORT", "9090"), file);
        assertEquals("abc=", merged.get("REARVIEW_MASTER_KEY"));
        assertEquals("9090", merged.get("PORT"));
        assertEquals("x y", merged.get("NAME"));
    }

    @Test
    void aMissingFileAddsNothingAndABadLineIsNotEchoed() throws IOException {
        assertEquals(Map.of("A", "1"), DotEnv.withFile(Map.of("A", "1"), dir.resolve(".env")));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> DotEnv.parse(List.of("s3cr3t-without-a-name")));
        assertFalse(e.getMessage().contains("s3cr3t"));
    }
}
