package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** UI 路径与 smbj 路径互转的纯函数单测。 */
public class SmbPathsTest {

    @Test
    public void normalizeAddsLeadingSlash() {
        assertEquals("/a/b", SmbPaths.normalize("a/b"));
    }

    @Test
    public void normalizeCollapsesDuplicateSlashes() {
        assertEquals("/a/b", SmbPaths.normalize("/a//b/"));
    }

    @Test
    public void normalizeConvertsBackslashes() {
        assertEquals("/a/b", SmbPaths.normalize("\\a\\b"));
    }

    @Test
    public void normalizeNullBecomesRoot() {
        assertEquals("/", SmbPaths.normalize(null));
    }

    @Test
    public void normalizeEmptyBecomesRoot() {
        assertEquals("/", SmbPaths.normalize("   "));
    }

    @Test
    public void toSmbRootIsEmpty() {
        assertEquals("", SmbPaths.toSmb("/"));
    }

    @Test
    public void toSmbUsesBackslashes() {
        assertEquals("docs\\2024", SmbPaths.toSmb("/docs/2024"));
    }

    @Test
    public void joinUnderRoot() {
        assertEquals("/file.txt", SmbPaths.join("/", "file.txt"));
    }

    @Test
    public void joinUnderSubdir() {
        assertEquals("/a/b/file.txt", SmbPaths.join("/a/b", "file.txt"));
    }

    @Test
    public void joinStripsLeadingSlashOfChild() {
        assertEquals("/a/file.txt", SmbPaths.join("/a", "/file.txt"));
    }

    @Test
    public void joinEmptyNameKeepsDirectory() {
        assertEquals("/a", SmbPaths.join("/a", ""));
    }

    @Test
    public void parentOfRootIsRoot() {
        assertEquals("/", SmbPaths.parent("/"));
    }

    @Test
    public void parentOfTopLevelIsRoot() {
        assertEquals("/", SmbPaths.parent("/a"));
    }

    @Test
    public void parentOfNested() {
        assertEquals("/a", SmbPaths.parent("/a/b"));
    }

    @Test
    public void fileNameOfPath() {
        assertEquals("b.txt", SmbPaths.fileName("/a/b.txt"));
    }

    @Test
    public void fileNameOfRootIsEmpty() {
        assertEquals("", SmbPaths.fileName("/"));
    }
}
