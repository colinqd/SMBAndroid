package org.smbclient.app.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 连接页「已保存连接」下拉框的条目构造与位置映射。
 *
 * <p>下拉框第一项固定为占位条目 {@link #PLACEHOLDER_LABEL}，表示未选择已保存连接；
 * 其余条目为按名称排序的已保存连接。新建连接由旁边的「新建」按钮负责，避免入口重复。</p>
 */
public final class ConnectionSelection {

    /** 下拉框第一项的占位标签，表示未选择任何已保存连接。 */
    public static final String PLACEHOLDER_LABEL = "选择已保存连接";

    private ConnectionSelection() {
    }

    /**
     * 构造下拉框显示列表：首项为占位项，随后是按名称升序排列的已保存连接。
     *
     * @param names 已保存连接名，允许为 null
     * @return 新的可变列表，首项总是 {@link #PLACEHOLDER_LABEL}
     */
    public static List<String> buildItems(List<String> names) {
        List<String> items = new ArrayList<>();
        items.add(PLACEHOLDER_LABEL);
        if (names == null) {
            return items;
        }
        List<String> sorted = new ArrayList<>();
        for (String name : names) {
            if (name != null && !name.trim().isEmpty()) {
                sorted.add(name);
            }
        }
        Collections.sort(sorted);
        items.addAll(sorted);
        return items;
    }

    /**
     * 下拉框位置转换为连接名。
     *
     * @return 位置 0（占位项）或越界时返回 null
     */
    public static String nameAt(List<String> items, int position) {
        if (items == null || position <= 0 || position >= items.size()) {
            return null;
        }
        return items.get(position);
    }

    /**
     * 连接名转换为下拉框位置。
     *
     * @return 命中时返回位置，未命中或名为空时回落到 0（占位项）
     */
    public static int positionOf(List<String> items, String name) {
        if (items == null || name == null) {
            return 0;
        }
        int index = items.indexOf(name);
        return index > 0 ? index : 0;
    }
}
