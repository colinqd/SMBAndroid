package org.smbclient.app;

import android.content.Context;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;

import org.smbclient.app.databinding.ItemFileBinding;
import org.smbclient.app.smb.FileEntry;

import java.util.List;

/**
 * 文件列表适配器。
 *
 * 与旧版差异：行布局改为 XML（item_file.xml），颜色全部走主题资源，
 * 不再在代码里写死 Color.WHITE / #333333，因此深色模式下不会出现白块。
 */
public class FileListAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final List<FileEntry> entries;

    public FileListAdapter(Context context, List<FileEntry> entries) {
        this.inflater = LayoutInflater.from(context);
        this.entries = entries;
    }

    public void submit(List<FileEntry> data) {
        entries.clear();
        if (data != null) {
            entries.addAll(data);
        }
        notifyDataSetChanged();
    }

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
        binding.tvArrow.setVisibility(entry.directory ? View.VISIBLE : View.GONE);

        boolean hasSize = !entry.directory && entry.sizeText != null && !entry.sizeText.isEmpty();
        binding.tvSize.setVisibility(hasSize ? View.VISIBLE : View.GONE);
        binding.tvSize.setText(
                hasSize ? entry.sizeText : "");

        boolean hasTime = entry.timeText != null && !entry.timeText.isEmpty();
        binding.tvTime.setVisibility(hasTime ? View.VISIBLE : View.GONE);
        binding.tvTime.setText(hasTime ? entry.timeText : "");
        binding.tvSep.setVisibility(hasSize && hasTime ? View.VISIBLE : View.GONE);

        return convertView;
    }
}
