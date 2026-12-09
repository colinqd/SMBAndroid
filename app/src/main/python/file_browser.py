from typing import Optional, List, Dict, Any
from connection import SMBConnectionManager
import json
import datetime


class FileBrowser:
    def __init__(self):
        self.conn_manager: Optional[SMBConnectionManager] = None
        self.current_path: str = "/"
        self.current_files: List[Dict[str, Any]] = []
        self.clipboard: Dict[str, Any] = {}
        # 最近一次 load_path / navigate_up 是否成功；Java 侧据此返回错误而不是静默展示旧列表
        self.last_load_ok: bool = False

    def set_connection(self, conn_manager: SMBConnectionManager):
        self.conn_manager = conn_manager
    
    def _format_size(self, size: int) -> str:
        try:
            size = int(size)
        except:
            return ""
        for unit in ['B', 'KB', 'MB', 'GB', 'TB']:
            if size < 1024.0:
                return f"{size:.1f} {unit}"
            size /= 1024.0
        return f"{size:.1f} PB"
    
    def _format_time(self, timestamp: float) -> str:
        try:
            if timestamp <= 0:
                return ""
            dt = datetime.datetime.fromtimestamp(timestamp)
            return dt.strftime('%Y-%m-%d %H:%M')
        except:
            return ""

    def load_path(self, path: str):
        self.current_files = []
        self.last_load_ok = False

        if not self.conn_manager:
            print("错误: 连接管理器未设置")
            return self.current_files

        if not self.conn_manager.conn:
            print("错误: SMB连接未建立")
            return self.current_files

        previous_path = self.current_path
        try:
            print(f"正在加载目录: {path}, 共享: {self.conn_manager.current_share}")
            files = self.conn_manager.list_path(
                self.conn_manager.current_share,
                path
            )
            print(f"获取到 {len(files) if files else 0} 个文件/目录")

            loaded: List[Dict[str, Any]] = []
            if files:
                for f in files:
                    try:
                        filename = str(f.filename) if f.filename else ""
                        if filename in (".", ".."):
                            continue

                        is_dir = bool(f.isDirectory)
                        file_size = int(f.file_size) if hasattr(f, 'file_size') else 0
                        size_str = self._format_size(file_size) if not is_dir else ""

                        last_write_time = 0
                        if hasattr(f, 'last_write_time'):
                            try:
                                last_write_time = float(f.last_write_time)
                            except:
                                pass
                        time_str = self._format_time(last_write_time)

                        loaded.append({
                            'filename': filename,
                            'isDirectory': is_dir,
                            'file_size': file_size,
                            'file_size_str': size_str,
                            'create_time': float(f.create_time) if hasattr(f, 'create_time') else 0,
                            'last_write_time': last_write_time,
                            'last_write_time_str': time_str,
                        })
                    except Exception as e:
                        print(f"处理文件条目失败: {e}")
                        continue

            loaded.sort(key=lambda x: (not x['isDirectory'], x['filename'].lower()))
            # 仅在列出成功时才切换 current_path，失败时保持原目录，
            # 避免后续新建/删除等操作作用到打不开的路径上
            self.current_files = loaded
            self.current_path = path
            self.last_load_ok = True
            print(f"成功加载 {len(self.current_files)} 个文件/目录")

        except Exception as e:
            print(f"加载目录失败: {str(e)}")
            import traceback
            traceback.print_exc()
            self.current_path = previous_path

        return self.current_files
    
    def get_current_files_json(self) -> str:
        return json.dumps(self.current_files, ensure_ascii=False)
    
    def get_current_path(self) -> str:
        return str(self.current_path)

    def navigate_up(self):
        # current_path 由 load_path 在成功后设置，失败时保持原目录不变
        if self.current_path == "/":
            self.last_load_ok = True
            return self.current_files
        parts = self.current_path.strip("/").split("/")
        parent = "/" if len(parts) <= 1 else "/" + "/".join(parts[:-1])
        return self.load_path(parent)

    def navigate_to(self, path: str):
        return self.load_path(path)

    def refresh(self):
        return self.load_path(self.current_path)

    def get_current_files(self) -> List[Dict[str, Any]]:
        return self.current_files

    def is_connected(self) -> bool:
        return (
            self.conn_manager is not None
            and self.conn_manager.conn is not None
            and self.conn_manager.is_connected
        )

    def get_full_path(self, filename: str) -> str:
        if self.current_path == "/":
            return "/" + filename
        return self.current_path + "/" + filename

    def create_directory(self, dir_name: str) -> str:
        if not self.conn_manager:
            return json.dumps([False, "未连接"])
        full_path = self.get_full_path(dir_name)
        return self.conn_manager.create_directory(
            self.conn_manager.current_share,
            full_path
        )

    def delete_item(self, filename: str, is_dir: bool) -> str:
        if not self.conn_manager:
            return json.dumps([False, "未连接"])
        full_path = self.get_full_path(filename)
        if is_dir:
            return self.conn_manager.delete_directory(
                self.conn_manager.current_share,
                full_path
            )
        else:
            return self.conn_manager.delete_file(
                self.conn_manager.current_share,
                full_path
            )

    def rename_item(self, old_name: str, new_name: str) -> str:
        if not self.conn_manager:
            return json.dumps([False, "未连接"])
        full_path = self.get_full_path(old_name)
        return self.conn_manager.rename(
            self.conn_manager.current_share,
            full_path,
            new_name
        )

    def _clipboard_add(self, operation: str, filename: str, is_dir: bool) -> int:
        """向剪贴板追加一个条目；操作类型或共享变化时重建剪贴板。返回当前条目数。"""
        item = {
            'filename': filename,
            'path': self.get_full_path(filename),
            'is_dir': is_dir,
        }
        share = self.conn_manager.current_share if self.conn_manager else ''
        cb = self.clipboard
        if (
            cb
            and cb.get('operation') == operation
            and cb.get('share') == share
            and isinstance(cb.get('items'), list)
        ):
            # 同名条目去重
            cb['items'] = [x for x in cb['items'] if x.get('filename') != filename]
            cb['items'].append(item)
        else:
            self.clipboard = {
                'operation': operation,
                'share': share,
                'items': [item],
            }
        return len(self.clipboard['items'])

    def copy_to_clipboard(self, filename: str, is_dir: bool) -> str:
        count = self._clipboard_add('copy', filename, is_dir)
        note = f"已复制 {filename} 到剪贴板" if count == 1 else f"已复制 {filename}（共 {count} 项）"
        return json.dumps([True, note])

    def cut_to_clipboard(self, filename: str, is_dir: bool) -> str:
        count = self._clipboard_add('cut', filename, is_dir)
        note = f"已剪切 {filename} 到剪贴板" if count == 1 else f"已剪切 {filename}（共 {count} 项）"
        return json.dumps([True, note])

    def paste_from_clipboard(self) -> str:
        if not self.clipboard:
            return json.dumps([False, "剪贴板为空"])

        if not self.conn_manager:
            return json.dumps([False, "未连接"])

        operation = self.clipboard.get('operation', '')
        items = self.clipboard.get('items') or []
        src_share = self.clipboard.get('share', '')

        if src_share != self.conn_manager.current_share:
            return json.dumps([False, "不支持跨共享操作"])

        if operation not in ('copy', 'cut'):
            return json.dumps([False, "未知操作"])

        ok_count = 0
        skipped = 0
        failures = []
        for item in items:
            src_path = item.get('path', '')
            filename = item.get('filename', '')
            dst_path = self.get_full_path(filename)

            if src_path == dst_path:
                skipped += 1  # 粘贴到原目录，跳过
                continue

            if operation == 'copy':
                result = self.conn_manager.copy_file(
                    self.conn_manager.current_share, src_path, dst_path)
            else:
                result = self.conn_manager.move_file(
                    self.conn_manager.current_share, src_path, dst_path)

            if json.loads(result)[0]:
                ok_count += 1
            else:
                failures.append(f"{filename}: {json.loads(result)[1]}")

        verb = "复制" if operation == 'copy' else "移动"
        if failures:
            if ok_count == 0:
                return json.dumps([False, f"{verb}失败: " + "；".join(failures)])
            # 部分失败时保留剪贴板，便于重试
            return json.dumps([True, f"{verb}完成 {ok_count} 项，失败 {len(failures)} 项"])

        if ok_count == 0 and skipped > 0:
            return json.dumps([False, "源和目标相同"])

        if operation == 'cut':
            self.clipboard = {}
        return json.dumps([True, f"{verb}完成 {ok_count} 项"])

    def has_clipboard(self) -> bool:
        return bool(self.clipboard)

    def is_last_load_ok(self) -> bool:
        return bool(self.last_load_ok)

    def get_clipboard_info(self) -> str:
        return json.dumps(self.clipboard, ensure_ascii=False)

    def clear_clipboard(self):
        self.clipboard = {}

    def download_file(self, filename: str, local_dir: str) -> str:
        if not self.conn_manager:
            return json.dumps([False, "未连接"])
        
        full_path = self.get_full_path(filename)
        local_path = local_dir.rstrip("/\\") + "/" + filename
        
        return self.conn_manager.download_file(
            self.conn_manager.current_share,
            full_path,
            local_path
        )

    def download_file_resume(self, filename: str, local_path: str, start_offset: int = 0) -> str:
        if not self.conn_manager:
            return json.dumps({"success": False, "message": "未连接"})
        
        full_path = self.get_full_path(filename)
        
        return self.conn_manager.download_file_resume(
            self.conn_manager.current_share,
            full_path,
            local_path,
            start_offset
        )

    def upload_file(self, filename: str, local_path: str) -> str:
        if not self.conn_manager:
            return json.dumps([False, "未连接"])
        
        remote_path = self.get_full_path(filename)
        
        return self.conn_manager.upload_file(
            self.conn_manager.current_share,
            local_path,
            remote_path
        )
