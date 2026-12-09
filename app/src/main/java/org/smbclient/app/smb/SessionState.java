package org.smbclient.app.smb;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 浏览会话状态（单一事实来源）。
 *
 * 之前的实现同时在 Python 的 FileBrowser.current_path 和 Java 的 currentPath +
 * backStack/forwardStack 中维护目录状态，两边不同步就会造成“标题与列表不一致”。
 * 现在 Java 侧是唯一权威，Python 侧只把路径当作执行参数。
 */
public final class SessionState {

    public static final String ROOT = "/";

    private final Deque<String> back = new ArrayDeque<>();
    private final Deque<String> forward = new ArrayDeque<>();
    private String currentPath = ROOT;
    private boolean viewingShares;

    public String currentPath() {
        return currentPath;
    }

    public boolean viewingShares() {
        return viewingShares;
    }

    public void setViewingShares(boolean viewingShares) {
        this.viewingShares = viewingShares;
    }

    /** 不可回退的路径切换（刷新、首次加载）。 */
    public void replaceCurrent(String path) {
        if (path != null && !path.isEmpty()) {
            currentPath = path;
        }
    }

    /**
     * 用户发起的导航。
     *
     * @return true 表示路径确实发生了变化（应该入栈并加载）
     */
    public boolean navigate(String newPath) {
        if (newPath == null || newPath.isEmpty() || newPath.equals(currentPath)) {
            return false;
        }
        back.push(currentPath);
        forward.clear();
        currentPath = newPath;
        return true;
    }

    /** @return 回退后的路径；无历史时返回 null */
    public String goBack() {
        if (back.isEmpty()) {
            return null;
        }
        forward.push(currentPath);
        currentPath = back.pop();
        return currentPath;
    }

    /** @return 前进后的路径；无历史时返回 null */
    public String goForward() {
        if (forward.isEmpty()) {
            return null;
        }
        back.push(currentPath);
        currentPath = forward.pop();
        return currentPath;
    }

    /** @return 回退目标路径，但不改变任何状态；无历史时返回 null */
    public String peekBack() {
        return back.isEmpty() ? null : back.peek();
    }

    /** @return 前进目标路径，但不改变任何状态；无历史时返回 null */
    public String peekForward() {
        return forward.isEmpty() ? null : forward.peek();
    }

    public void clearHistory() {
        back.clear();
        forward.clear();
    }

    /** 断开连接或切换共享时重置。 */
    public void reset() {
        back.clear();
        forward.clear();
        currentPath = ROOT;
        viewingShares = false;
    }

    public boolean canGoBack() {
        return !back.isEmpty();
    }

    public boolean canGoForward() {
        return !forward.isEmpty();
    }
}
