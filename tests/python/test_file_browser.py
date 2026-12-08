# -*- coding: utf-8 -*-
"""文件列表、格式化与剪贴板约束测试（对应 TESTPLAN PY-07 ~ PY-15）。"""
import json

import pytest

from file_browser import FileBrowser


class FakeEntry(object):
    def __init__(self, name, is_dir=False, size=0, mtime=0):
        self.filename = name
        self.isDirectory = is_dir
        self.file_size = size
        self.last_write_time = mtime
        self.create_time = mtime


class FakeManager(object):
    def __init__(self, entries=None, share='pub'):
        self.conn = object()
        self.is_connected = True
        self.current_share = share
        self._entries = entries or []
        self.calls = []

    def list_path(self, share, path):
        return list(self._entries)

    def copy_file(self, share, src, dst):
        self.calls.append(('copy', src, dst))
        return json.dumps([True, '复制成功'])

    def move_file(self, share, src, dst):
        self.calls.append(('move', src, dst))
        return json.dumps([True, '移动成功'])


def make_browser(entries=None, share='pub'):
    b = FileBrowser()
    b.set_connection(FakeManager(entries, share))
    return b


# ---------- 格式化 ----------

def test_format_size_units():
    b = FileBrowser()
    assert b._format_size(0) == '0.0 B'
    assert b._format_size(1023) == '1023.0 B'
    assert b._format_size(1024) == '1.0 KB'
    assert b._format_size(1024 * 1024) == '1.0 MB'
    assert b._format_size(1024 ** 3) == '1.0 GB'


def test_format_size_handles_garbage():
    b = FileBrowser()
    assert b._format_size('not-a-number') == ''


def test_format_time_zero_and_valid():
    b = FileBrowser()
    assert b._format_time(0) == ''
    assert b._format_time(-1) == ''
    assert len(b._format_time(1700000000)) == 16


# ---------- 目录加载 ----------

def test_load_path_sorts_dirs_first_then_name():
    b = make_browser([
        FakeEntry('b.txt', size=10),
        FakeEntry('Zdir', is_dir=True),
        FakeEntry('a.txt', size=20),
        FakeEntry('Adir', is_dir=True),
    ])
    files = b.load_path('/')
    names = [f['filename'] for f in files]
    assert names == ['Adir', 'Zdir', 'a.txt', 'b.txt']


def test_load_path_skips_dot_entries():
    b = make_browser([FakeEntry('.'), FakeEntry('..'), FakeEntry('real.txt')])
    files = b.load_path('/')
    assert [f['filename'] for f in files] == ['real.txt']


def test_load_path_returns_empty_without_connection():
    b = FileBrowser()
    assert b.load_path('/') == []


def test_load_path_survives_bad_entry():
    class BadEntry(object):
        filename = 'bad'
        isDirectory = False
        file_size = 'oops'      # int() 会失败，该条应被跳过
        last_write_time = 'x'
        create_time = 0

    b = make_browser([BadEntry(), FakeEntry('ok.txt')])
    files = b.load_path('/')
    assert [f['filename'] for f in files] == ['ok.txt']


def test_navigate_up_from_root_stays_root():
    b = make_browser()
    b.current_path = '/'
    b.navigate_up()
    assert b.current_path == '/'


def test_navigate_up_from_nested():
    b = make_browser()
    b.current_path = '/a/b/c'
    b.navigate_up()
    assert b.current_path == '/a/b'


def test_is_connected_requires_live_conn():
    b = FileBrowser()
    assert b.is_connected() is False
    b.set_connection(FakeManager())
    assert b.is_connected() is True
    b.conn_manager.conn = None
    assert b.is_connected() is False


# ---------- 剪贴板 ----------

def test_clipboard_empty_paste_rejected():
    b = make_browser()
    out = json.loads(b.paste_from_clipboard())
    assert out[0] is False
    assert '剪贴板为空' in out[1]


def test_clipboard_copy_then_paste_same_dir_rejected():
    b = make_browser()
    b.current_path = '/'
    b.copy_to_clipboard('a.txt', False)
    out = json.loads(b.paste_from_clipboard())
    assert out[0] is False
    assert '源和目标相同' in out[1]


def test_clipboard_cross_share_rejected():
    b = make_browser()
    b.current_path = '/'
    b.copy_to_clipboard('a.txt', False)
    b.conn_manager.current_share = 'other'
    out = json.loads(b.paste_from_clipboard())
    assert out[0] is False
    assert '跨共享' in out[1]


def test_clipboard_copy_paste_calls_copy_file():
    b = make_browser()
    b.current_path = '/src'
    b.copy_to_clipboard('a.txt', False)
    b.current_path = '/dst'
    out = json.loads(b.paste_from_clipboard())
    assert out[0] is True
    assert b.conn_manager.calls == [('copy', '/src/a.txt', '/dst/a.txt')]
    # 复制后剪贴板应保留
    assert b.has_clipboard() is True


def test_clipboard_cut_paste_clears_clipboard():
    b = make_browser()
    b.current_path = '/src'
    b.cut_to_clipboard('a.txt', False)
    b.current_path = '/dst'
    out = json.loads(b.paste_from_clipboard())
    assert out[0] is True
    assert b.conn_manager.calls == [('move', '/src/a.txt', '/dst/a.txt')]
    assert b.has_clipboard() is False


def test_clipboard_info_and_clear():
    b = make_browser()
    b.current_path = '/'
    b.cut_to_clipboard('a.txt', False)
    info = json.loads(b.get_clipboard_info())
    assert info['operation'] == 'cut'
    assert info['filename'] == 'a.txt'
    b.clear_clipboard()
    assert b.has_clipboard() is False


def test_operations_require_connection():
    b = FileBrowser()
    assert json.loads(b.create_directory('x'))[0] is False
    assert json.loads(b.delete_item('x', False))[0] is False
    assert json.loads(b.rename_item('x', 'y'))[0] is False
    assert json.loads(b.download_file('x', '/tmp'))[0] is False
    assert json.loads(b.upload_file('x', '/tmp/x'))[0] is False
