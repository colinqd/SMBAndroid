# -*- coding: utf-8 -*-
"""密码加解密降级测试（对应 P0-04）。

核心不变量：无论加密/解密是否成功，用户密码都不得被静默改写成空串。
"""
import json

import pytest

import settings


class OkHelper(object):
    """可用的加解密器：密文形如 ENC(<明文>)。"""

    @staticmethod
    def encrypt(value):
        return 'ENC(' + value + ')'

    @staticmethod
    def decrypt(value):
        if not (value.startswith('ENC(') and value.endswith(')')):
            raise ValueError('bad ciphertext')
        return value[4:-1]


class FailingHelper(object):
    @staticmethod
    def encrypt(value):
        raise RuntimeError('keystore unavailable')

    @staticmethod
    def decrypt(value):
        raise RuntimeError('keystore unavailable')


class EmptyReturningHelper(object):
    @staticmethod
    def encrypt(value):
        return ''

    @staticmethod
    def decrypt(value):
        return ''


@pytest.fixture()
def install_helper(monkeypatch):
    """将指定的 crypto helper 注入 settings 模块，测试结束后自动还原。"""

    def _install(helper):
        monkeypatch.setattr(settings, '_crypto_helper', helper)
        monkeypatch.setattr(settings, 'HAS_CHAQUO', True)
        return helper

    return _install


# ---------- encrypt_value ----------

def test_encrypt_value_adds_prefix(install_helper):
    install_helper(OkHelper)
    assert settings.encrypt_value('p@ss') == 'enc:v1:ENC(p@ss)'


def test_encrypt_value_keeps_empty_string(install_helper):
    install_helper(OkHelper)
    assert settings.encrypt_value('') == ''
    assert settings.encrypt_value(None) == ''


def test_encrypt_value_returns_none_when_helper_raises(install_helper):
    install_helper(FailingHelper)
    assert settings.encrypt_value('p@ss') is None


def test_encrypt_value_returns_none_when_helper_returns_empty(install_helper):
    install_helper(EmptyReturningHelper)
    assert settings.encrypt_value('p@ss') is None


def test_encrypt_value_returns_none_when_helper_missing(monkeypatch):
    monkeypatch.setattr(settings, '_crypto_helper', None)
    monkeypatch.setattr(settings, 'HAS_CHAQUO', False)
    assert settings.encrypt_value('p@ss') is None


def test_encrypt_value_is_idempotent_for_prefixed_input(install_helper):
    install_helper(OkHelper)
    once = settings.encrypt_value('p@ss')
    assert settings.encrypt_value(once) == once


# ---------- decrypt_value ----------

def test_decrypt_value_strips_prefix(install_helper):
    install_helper(OkHelper)
    assert settings.decrypt_value('enc:v1:ENC(p@ss)') == 'p@ss'


def test_decrypt_value_supports_legacy_without_prefix(install_helper):
    install_helper(OkHelper)
    assert settings.decrypt_value('ENC(p@ss)') == 'p@ss'


def test_decrypt_value_returns_none_on_failure(install_helper):
    install_helper(FailingHelper)
    assert settings.decrypt_value('enc:v1:whatever') is None


def test_decrypt_value_returns_none_when_helper_missing(monkeypatch):
    monkeypatch.setattr(settings, '_crypto_helper', None)
    monkeypatch.setattr(settings, 'HAS_CHAQUO', False)
    assert settings.decrypt_value('enc:v1:whatever') is None


# ---------- _encrypt_connection_data ----------

def test_connection_data_marks_flag_on_success(install_helper):
    install_helper(OkHelper)
    out = settings.Settings._encrypt_connection_data({'password': 'p@ss'})
    assert out['password'] == 'enc:v1:ENC(p@ss)'
    assert out['password_encrypted'] is True


def test_connection_data_keeps_plaintext_when_encrypt_fails(install_helper):
    """关键回归：加密不可用时必须保留明文，且不得写加密标记。"""
    install_helper(FailingHelper)
    out = settings.Settings._encrypt_connection_data({'password': 'p@ss'})
    assert out['password'] == 'p@ss'
    assert 'password_encrypted' not in out


def test_connection_data_skips_empty_password(install_helper):
    install_helper(OkHelper)
    out = settings.Settings._encrypt_connection_data({'password': ''})
    assert out['password'] == ''
    assert 'password_encrypted' not in out


def test_connection_data_drops_stale_flag_for_empty_password(install_helper):
    install_helper(OkHelper)
    out = settings.Settings._encrypt_connection_data(
        {'password': '', 'password_encrypted': True})
    assert 'password_encrypted' not in out


# ---------- _decrypt_connection_data ----------

def test_decrypt_data_restores_plaintext(install_helper):
    install_helper(OkHelper)
    out = settings.Settings._decrypt_connection_data(
        {'password': 'enc:v1:ENC(p@ss)', 'password_encrypted': True})
    assert out['password'] == 'p@ss'
    assert 'password_encrypted' not in out


def test_decrypt_data_keeps_value_when_decrypt_fails(install_helper):
    """关键回归：解密失败时不得把密码改成空串。"""
    install_helper(FailingHelper)
    out = settings.Settings._decrypt_connection_data(
        {'password': 'enc:v1:garbage', 'password_encrypted': True})
    assert out['password'] == 'enc:v1:garbage'
    assert out['password_decrypt_failed'] is True


def test_decrypt_data_passes_through_legacy_plaintext(install_helper):
    install_helper(OkHelper)
    out = settings.Settings._decrypt_connection_data({'password': 'plain'})
    assert out['password'] == 'plain'
    assert 'password_encrypted' not in out


# ---------- 整体持久化与迁移 ----------

def test_save_and_load_roundtrip(install_helper, tmp_path):
    install_helper(OkHelper)
    cfg = tmp_path / 'servers.json'
    settings.Settings._config_path = str(cfg)
    try:
        assert settings.Settings.save_servers({
            'nas': {'server_ip': '192.168.1.10', 'port': '445',
                    'username': 'u', 'password': 'p@ss', 'share_name': 'pub'}})

        raw = json.loads(cfg.read_text(encoding='utf-8'))
        assert raw['nas']['password'].startswith(settings.ENCRYPTED_PREFIX)

        loaded = settings.Settings.load_servers()
        assert loaded['nas']['password'] == 'p@ss'
    finally:
        settings.Settings._config_path = None


def test_load_survives_corrupted_json(install_helper, tmp_path):
    install_helper(OkHelper)
    cfg = tmp_path / 'servers.json'
    cfg.write_text('{not json', encoding='utf-8')
    settings.Settings._config_path = str(cfg)
    try:
        assert settings.Settings.load_servers() == {}
    finally:
        settings.Settings._config_path = None


def test_save_connection_json_persists_protocol(install_helper, tmp_path):
    """协议选择必须随连接保存，否则 SMB2/3 选项在重启后回退为自动。"""
    install_helper(OkHelper)
    cfg = tmp_path / 'servers.json'
    settings.Settings._config_path = str(cfg)
    try:
        import connection
        manager = connection.SMBConnectionManager()
        payload = json.dumps({
            'name': 'nas', 'server_ip': '192.168.1.10', 'port': '445',
            'username': 'u', 'password': 'p@ss', 'share_name': 'pub',
            'protocol': 'SMB2',
        })
        assert json.loads(manager.save_connection_json(payload))[0] is True

        loaded = settings.Settings.load_servers()
        assert loaded['nas']['protocol'] == 'SMB2'
        assert json.loads(manager.get_all_connections_json())['nas']['protocol'] == 'SMB2'
    finally:
        settings.Settings._config_path = None
