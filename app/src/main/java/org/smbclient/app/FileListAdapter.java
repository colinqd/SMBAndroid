package org.smbclient.app;

import android.content.Context;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;

import androidx.core.content.ContextCompat;

import org.smbclient.app.databinding.ItemFileBinding;
import org.smbclient.app.smb.FileEntry;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 文件列表适配器。
 *
 * 与旧版差异：行布局改为 XML（item_file.xml），颜色全部走主题资源，
 * 不再在代码里写死 Color.WHITE / #333333，因此深色模式下不会出现白块。
 * 支持多选模式：显示勾选框并高亮已选行。
 */
public class FileListAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final List<FileEntry> entries;
    private final Context context;
    private boolean selectionMode;
    private final Set<String> selectedNames = new LinkedHashSet<>();

    public FileListAdapter(Context context, List<FileEntry> entries) {
        this.context = context.getApplicationContext();
        this.inflater = LayoutInflater.from(context);
        this.entries = entries;
    }

    public void submit(List<FileEntry> data) {
        entries.clear();
        if (data != null) {
            entries.addAll(data);
        }
        // 换目录后旧的选择项已无意义
        selectedNames.retainAll(namesOf(entries));
        notifyDataSetChanged();
    }

    private static List<String> namesOf(List<FileEntry> list) {
        List<String> names = new ArrayList<>();
        for (FileEntry e : list) {
            names.add(e.filename);
        }
        return names;
    }

    // ------------------------------------------------------------------
    // 多选
    // ------------------------------------------------------------------

    public void setSelectionMode(boolean mode) {
        selectionMode = mode;
        if (!mode) {
            selectedNames.clear();
        }
        notifyDataSetChanged();
    }

    public boolean isSelectionMode() {
        return selectionMode;
    }

    /** @return 切换后的选中状态 */
    public boolean toggleSelected(String name) {
        if (selectedNames.contains(name)) {
            selectedNames.remove(name);
        } else {
            selectedNames.add(name);
        }
        notifyDataSetChanged();
        return selectedNames.contains(name);
    }

    public void addSelected(String name) {
        selectedNames.add(name);
        notifyDataSetChanged();
    }

    public void selectAll() {
        selectedNames.clear();
        for (FileEntry e : entries) {
            selectedNames.add(e.filename);
        }
        notifyDataSetChanged();
    }

    public void clearSelection() {
        selectedNames.clear();
        notifyDataSetChanged();
    }

    public boolean isSelected(String name) {
        return selectedNames.contains(name);
    }

    public int selectedCount() {
        return selectedNames.size();
    }

    /** @return 当前列表中被选中的条目（按列表顺序） */
    public List<FileEntry> selectedEntries() {
        List<FileEntry> out = new ArrayList<>();
        for (FileEntry e : entries) {
            if (selectedNames.contains(e.filename)) {
                out.add(e);
            }
        }
        return out;
    }

    public boolean allSelected() {
        return !entries.isEmpty() && selectedNames.size() >= entries.size();
    }

    // ------------------------------------------------------------------

    @Override
    public int getCount() {
        return entries == null ? 0 : entries.size();
    }

    @Override
    public FileEntry getItem(int position) {
        return entries != null && position >= 0 && position < entries.size() ? entries.get(position) : null;
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ItemFileBinding binding;
        if (convertView == null) {
            binding = ItemFileBinding.inflate(inflater, parent, false);
            convertView = binding.getRoot();
            convertView.setTag(binding);
        } else {
            binding = (ItemFileBinding) convertView.getTag();
        }

        FileEntry entry = getItem(position);
        if (entry == null) {
            return convertView;
        }

        binding.tvIcon.setText(entry.directory ? "\uD83D\uDCC1" : "\uD83D\uDCC4");
        binding.tvName.setText(entry.filename);
        binding.tvName.setTypeface(null, entry.directory ? Typeface.BOLD : Typeface.NORMAL);
        binding.tvArrow.setVisibility(entry.directory && !selectionMode ? View.VISIBLE : View.GONE);

        boolean hasSize = !entry.directory && entry.sizeText != null && !entry.sizeText.isEmpty();
        binding.tvSize.setVisibility(hasSize ? View.VISIBLE : View.GONE);
        binding.tvSize.setText(
                hasSize ? entry.sizeText : "");

        boolean hasTime = entry.timeText != null && !entry.timeText.isEmpty();
        binding.tvTime.setVisibility(hasTime ? View.VISIBLE : View.GONE);
        binding.tvTime.setText(hasTime ? entry.timeText : "");
        binding.tvSep.setVisibility(hasSize && hasTime ? View.VISIBLE : View.GONE);

        boolean selected = selectionMode && selectedNames.contains(entry.filename);
        binding.tvCheck.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        binding.tvCheck.setText(selected ? "☑" : "☐");
        binding.getRoot().setBackgroundColor(selected
                ? ContextCompat.getColor(context, R.color.item_selected_bg)
                : ContextCompat.getColor(context, R.color.surface));

        return convertView;
    }
}
