package com.jd.genie.agent.context;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class ArtifactOffloaderTest {

    @Test
    void offloadIfNeeded_keepsSmallOutputInline(@TempDir Path tempDir) {
        ArtifactOffloader offloader = new ArtifactOffloader(true, 200, tempDir.toString());
        String small = "short tool result";
        assertEquals(small, offloader.offloadIfNeeded("conv-1", "web_search", "tc-1", small));
    }

    @Test
    void offloadIfNeeded_offloadsLargeOutputAndReadsWithPagination(@TempDir Path tempDir) {
        ArtifactOffloader offloader = new ArtifactOffloader(true, 100, tempDir.toString());
        String large = "HEADER_" + "0123456789".repeat(50) + "_END";

        String pointer = offloader.offloadIfNeeded("conv-1", "web_search", "tc-2", large);
        assertTrue(pointer.startsWith(ArtifactOffloader.OFFLOAD_HEADER_PREFIX));
        assertTrue(pointer.contains("read_artifact"));

        Matcher m = Pattern.compile("id=([a-zA-Z0-9_-]+)").matcher(pointer);
        assertTrue(m.find());
        String artifactId = m.group(1);

        String page1 = offloader.readArtifact("conv-1", artifactId, 0, 150);
        assertTrue(page1.contains("HEADER_"));
        assertTrue(page1.contains("hasMore=true"));

        String page2 = offloader.readArtifact("conv-1", artifactId, 450, 200);
        assertTrue(page2.contains("_END"));
        assertTrue(page2.contains("hasMore=false"));
    }

    @Test
    void readArtifact_blocksMissingOrTraversalIds(@TempDir Path tempDir) {
        ArtifactOffloader offloader = new ArtifactOffloader(true, 100, tempDir.toString());
        String res = offloader.readArtifact("conv-1", "../../etc/passwd", 0, 100);
        assertTrue(res.startsWith("Error: artifact not found"));
    }
}
