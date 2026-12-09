package org.smbclient.app.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** {@link ConnectionSelection} 的纯逻辑测试（占位项与位置映射）。 */
public class ConnectionSelectionTest {

    @Test
    public void buildItemsWithoutNamesOnlyContainsPlaceholder() {
        List<String> items = ConnectionSelection.buildItems(null);
        assertEquals(1, items.size());
        assertEquals(ConnectionSelection.PLACEHOLDER_LABEL, items.get(0));
    }

    @Test
    public void buildItemsPutsPlaceholderFirstAndSortsNames() {
        List<String> items = ConnectionSelection.buildItems(
                Arrays.asList("office", "Home", "lab"));
        assertEquals(4, items.size());
        assertEquals(ConnectionSelection.PLACEHOLDER_LABEL, items.get(0));
        assertEquals("Home", items.get(1));
        assertEquals("lab", items.get(2));
        assertEquals("office", items.get(3));
    }

    @Test
    public void buildItemsSkipsBlankNames() {
        List<String> items = ConnectionSelection.buildItems(Arrays.asList("", null, "   ", "nas"));
        assertEquals(2, items.size());
        assertEquals("nas", items.get(1));
    }

    @Test
    public void buildItemsDoesNotMutateInput() {
        List<String> input = new ArrayList<>(Arrays.asList("b", "a"));
        ConnectionSelection.buildItems(input);
        assertEquals(Arrays.asList("b", "a"), input);
    }

    @Test
    public void nameAtReturnsNullForPlaceholderPosition() {
        List<String> items = ConnectionSelection.buildItems(Arrays.asList("nas"));
        assertNull(ConnectionSelection.nameAt(items, 0));
        assertEquals("nas", ConnectionSelection.nameAt(items, 1));
    }

    @Test
    public void nameAtReturnsNullForOutOfRange() {
        List<String> items = ConnectionSelection.buildItems(Arrays.asList("nas"));
        assertNull(ConnectionSelection.nameAt(items, 5));
        assertNull(ConnectionSelection.nameAt(items, -1));
        assertNull(ConnectionSelection.nameAt(null, 1));
    }

    @Test
    public void positionOfFindsKnownName() {
        List<String> items = ConnectionSelection.buildItems(Arrays.asList("nas", "lab"));
        assertEquals(1, ConnectionSelection.positionOf(items, "lab"));
        assertEquals(2, ConnectionSelection.positionOf(items, "nas"));
    }

    @Test
    public void positionOfFallsBackToPlaceholder() {
        List<String> items = ConnectionSelection.buildItems(Arrays.asList("nas"));
        assertEquals(0, ConnectionSelection.positionOf(items, "missing"));
        assertEquals(0, ConnectionSelection.positionOf(items, null));
        assertEquals(0, ConnectionSelection.positionOf(items, ConnectionSelection.PLACEHOLDER_LABEL));
    }
}
