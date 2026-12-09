package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

/** 会话状态单测：保证标题、列表、前进后退栈三者永不错位。 */
public class SessionStateTest {

    private SessionState state;

    @Before
    public void setUp() {
        state = new SessionState();
    }

    @Test
    public void startsAtRootWithoutHistory() {
        assertEquals("/", state.currentPath());
        assertFalse(state.canGoBack());
        assertFalse(state.canGoForward());
        assertFalse(state.viewingShares());
    }

    @Test
    public void navigatePushesPreviousPath() {
        assertTrue(state.navigate("/a"));
        assertEquals("/a", state.currentPath());
        assertTrue(state.canGoBack());
        assertEquals("/", state.goBack());
        assertEquals("/", state.currentPath());
        assertTrue(state.canGoForward());
        assertEquals("/a", state.goForward());
    }

    @Test
    public void navigateToSamePathIsNoop() {
        assertFalse(state.navigate("/"));
        assertFalse(state.canGoBack());
    }

    @Test
    public void navigateClearsForwardStack() {
        state.navigate("/a");
        state.goBack();
        assertTrue(state.canGoForward());
        state.navigate("/b");
        assertFalse(state.canGoForward());
        assertEquals("/b", state.currentPath());
    }

    @Test
    public void backAndForwardReturnNullWhenEmpty() {
        assertNull(state.goBack());
        assertNull(state.goForward());
        assertEquals("/", state.currentPath());
    }

    @Test
    public void peekReturnsTargetWithoutChangingState() {
        assertNull(state.peekBack());
        assertNull(state.peekForward());
        state.navigate("/a");
        assertEquals("/", state.peekBack());
        assertEquals("/a", state.currentPath()); // peek 不改变当前路径
        assertTrue(state.canGoBack());
        state.goBack();
        assertEquals("/a", state.peekForward());
        assertEquals("/", state.currentPath());
        assertEquals("/a", state.goForward());
    }

    @Test
    public void deepNavigationChain() {
        state.navigate("/a");
        state.navigate("/a/b");
        state.navigate("/a/b/c");
        assertEquals("/a/b/c", state.currentPath());
        assertEquals("/a/b", state.goBack());
        assertEquals("/a", state.goBack());
        assertEquals("/", state.goBack());
        assertFalse(state.canGoBack());
        assertEquals("/", state.currentPath());
    }

    @Test
    public void replaceCurrentDoesNotTouchHistory() {
        state.navigate("/a");
        state.replaceCurrent("/a/b");
        assertEquals("/a/b", state.currentPath());
        assertTrue(state.canGoBack());
        assertEquals("/", state.goBack());
    }

    @Test
    public void replaceCurrentIgnoresEmpty() {
        state.replaceCurrent("");
        assertEquals("/", state.currentPath());
        state.replaceCurrent(null);
        assertEquals("/", state.currentPath());
    }

    @Test
    public void resetClearsEverything() {
        state.navigate("/a");
        state.setViewingShares(true);
        state.reset();
        assertEquals("/", state.currentPath());
        assertFalse(state.canGoBack());
        assertFalse(state.canGoForward());
        assertFalse(state.viewingShares());
    }

    @Test
    public void clearHistoryKeepsCurrentPath() {
        state.navigate("/a");
        state.clearHistory();
        assertEquals("/a", state.currentPath());
        assertFalse(state.canGoBack());
    }
}
