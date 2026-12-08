package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

/** 续传键与远端路径拼接单测（覆盖旧实现的双斜杠缺陷）。 */
public class TransferKeysTest {

    @Test
    public void rootDirectoryProducesSingleSlash() {
        assertEquals("1.2.3.4_pub_/a.txt",
                TransferKeys.build("1.2.3.4", "pub", "/", "a.txt"));
    }

    @Test
    public void deepDirectoryKeepsSingleSlash() {
        assertEquals("1.2.3.4_pub_/a/b/c.txt",
                TransferKeys.build("1.2.3.4", "pub", "/a/b", "c.txt"));
    }

    @Test
    public void trailingSlashIsNormalized() {
        assertEquals("/a/b/c.txt", TransferKeys.joinRemote("/a/b/", "c.txt"));
    }

    @Test
    public void missingLeadingSlashIsAdded() {
        assertEquals("/rel/a.txt", TransferKeys.joinRemote("rel", "a.txt"));
    }

    @Test
    public void emptyPathFallsBackToRoot() {
        assertEquals("/a.txt", TransferKeys.joinRemote("", "a.txt"));
        assertEquals("/a.txt", TransferKeys.joinRemote(null, "a.txt"));
    }

    @Test
    public void neverEmitsDoubleSlash() {
        String[] paths = {"/", "", null, "/a", "/a/", "a/", "/a/b/"};
        for (String path : paths) {
            String joined = TransferKeys.joinRemote(path, "f.txt");
            assertFalse("double slash in " + joined, joined.contains("//"));
            assertFalse("trailing slash in " + joined, joined.endsWith("/"));
        }
    }

    @Test
    public void nullInputsDegradeGracefully() {
        assertEquals("__/f.txt", TransferKeys.build(null, null, "/", "f.txt"));
    }
}
