# -*- coding: utf-8 -*-
"""SMB 路径规范化与目录状态测试（对应 TESTPLAN PY-01 ~ PY-06）。"""
from connection import SMBConnectionManager
from file_browser import FileBrowser


def test_normalize_path_root():
    m = SMBConnectionManager()
    assert m._normalize_path('/') == '\\'
    assert m._normalize_path('') == '\\'


def test_normalize_path_adds_leading_and_trailing_separator():
    m = SMBConnectionManager()
    assert m._normalize_path('a/b') == '\\a\\b\\'


def test_normalize_path_idempotent():
    m = SMBConnectionManager()
    assert m._normalize_path('\\a\\b') == '\\a\\b\\'
    assert m._normalize_path('\\a\\b\\') == '\\a\\b\\'


def test_normalize_file_path_has_no_trailing_separator():
    m = SMBConnectionManager()
    assert m._normalize_file_path('/dir/f.txt') == '\\dir\\f.txt'
    assert m._normalize_file_path('/') == '\\'


def test_get_full_path_from_root_and_nested():
    b = FileBrowser()
    b.current_path = '/'
    assert b.get_full_path('a.txt') == '/a.txt'
    b.current_path = '/a/b'
    assert b.get_full_path('a.txt') == '/a/b/a.txt'
