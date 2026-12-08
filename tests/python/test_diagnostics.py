# -*- coding: utf-8 -*-
"""网络诊断逻辑测试（对应 TESTPLAN PY-16 ~ PY-19 与 P2-01 去重）。"""
import json

import pytest

from network_diagnostics import NetworkDiagnostics


@pytest.fixture()
def local_192(monkeypatch):
    monkeypatch.setattr(NetworkDiagnostics, 'get_local_network_info', staticmethod(lambda: {
        'hostname': 'phone',
        'local_ip': '192.168.1.20',
        'network_prefix': '192.168.1',
        'subnet': '192.168.1.0/24',
    }))


def probe(open_, timeout=False, message=None):
    return {
        'open': open_,
        'timeout': timeout,
        'message': message or ('端口 445 开放' if open_ else '端口 445 关闭或被阻止'),
    }


# ---------- 网段判定 ----------

def test_same_subnet_is_not_cross(local_192):
    out = NetworkDiagnostics.check_cross_subnet('192.168.1.10')
    assert out['cross_subnet'] is False
    assert out['message'] == '同一网段'
    assert out['local_subnet'] == '192.168.1.0/24'


def test_different_subnet_is_cross_and_has_suggestion(local_192):
    out = NetworkDiagnostics.check_cross_subnet('10.0.0.5')
    assert out['cross_subnet'] is True
    assert out['target_subnet'] == '10.0.0.0/24'
    assert out.get('suggestion')


def test_invalid_ip_reports_format_error(local_192):
    out = NetworkDiagnostics.check_cross_subnet('abc')
    assert out['cross_subnet'] is False
    assert '无效' in out['message']


def test_unknown_local_network_degrades_safely(monkeypatch):
    monkeypatch.setattr(NetworkDiagnostics, 'get_local_network_info',
                        staticmethod(lambda: {'error': 'no network'}))
    out = NetworkDiagnostics.check_cross_subnet('192.168.1.10')
    assert out['cross_subnet'] is False
    assert '无法获取' in out['message']


# ---------- 探测去重（P2-01 回归） ----------

def test_full_diagnostics_probes_target_exactly_once(monkeypatch, local_192):
    """每次诊断只能建连一次：旧实现 ping_host + check_port 各探一通，白等一次超时。"""
    calls = []

    def fake_probe(ip, port, timeout=3):
        calls.append((ip, port))
        return probe(True)

    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp', staticmethod(fake_probe))
    NetworkDiagnostics.full_diagnostics('192.168.1.10')

    assert calls == [('192.168.1.10', 445)]


def test_ping_host_and_check_port_share_implementation(monkeypatch):
    calls = []

    def fake_probe(ip, port, timeout=3):
        calls.append(port)
        return probe(True)

    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp', staticmethod(fake_probe))
    assert NetworkDiagnostics.ping_host('1.2.3.4')['reachable'] is True
    assert NetworkDiagnostics.check_port('1.2.3.4', 445)['open'] is True
    assert calls == [445, 445]


def test_ping_host_reports_timeout(monkeypatch):
    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp',
                        staticmethod(lambda ip, port, timeout=3: probe(False, True, '连接超时')))
    out = NetworkDiagnostics.ping_host('1.2.3.4')
    assert out['reachable'] is False
    assert out['message'] == '连接超时'


def test_ping_host_reports_blocked(monkeypatch):
    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp',
                        staticmethod(lambda ip, port, timeout=3: probe(False)))
    out = NetworkDiagnostics.ping_host('1.2.3.4')
    assert out['reachable'] is False
    assert '不可达' in out['message']


# ---------- 完整诊断 ----------

def test_full_diagnostics_reports_pass(monkeypatch, local_192):
    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp',
                        staticmethod(lambda ip, port, timeout=3: probe(True)))

    data = json.loads(NetworkDiagnostics.full_diagnostics('192.168.1.10'))
    assert data['host_reachable']['reachable'] is True
    assert data['port_check']['open'] is True
    assert '通过' in data['recommendations'][0]


def test_full_diagnostics_same_subnet_closed_port(monkeypatch, local_192):
    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp',
                        staticmethod(lambda ip, port, timeout=3: probe(False)))

    data = json.loads(NetworkDiagnostics.full_diagnostics('192.168.1.10'))
    joined = ' '.join(data['recommendations'])
    assert data['host_reachable']['reachable'] is False
    assert '端口' in joined
    assert 'SMB 服务' in joined


def test_full_diagnostics_cross_subnet_closed_port(monkeypatch, local_192):
    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp',
                        staticmethod(lambda ip, port, timeout=3: probe(False)))

    data = json.loads(NetworkDiagnostics.full_diagnostics('10.0.0.5'))
    joined = ' '.join(data['recommendations'])
    assert '跨网段' in joined
    assert '路由' in joined


def test_full_diagnostics_keeps_all_sections(monkeypatch, local_192):
    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp',
                        staticmethod(lambda ip, port, timeout=3: probe(True)))

    data = json.loads(NetworkDiagnostics.full_diagnostics('192.168.1.10', port=1445))
    for key in ('local_info', 'subnet_check', 'host_reachable', 'port_check', 'recommendations'):
        assert key in data


# ---------- 连接前预检 ----------

def test_try_connect_passes_when_port_open(monkeypatch, local_192):
    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp',
                        staticmethod(lambda ip, port, timeout=3: probe(True)))
    ok, message, diagnostics = NetworkDiagnostics.try_connect_with_diagnostics(
        '192.168.1.10', 445, 'u', 'p')
    assert ok is True
    assert diagnostics['port']['open'] is True


def test_try_connect_hints_cross_subnet(monkeypatch, local_192):
    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp',
                        staticmethod(lambda ip, port, timeout=3: probe(False)))
    ok, message, _ = NetworkDiagnostics.try_connect_with_diagnostics(
        '10.0.0.5', 445, 'u', 'p')
    assert ok is False
    assert '跨网段' in message


def test_try_connect_hints_same_subnet(monkeypatch, local_192):
    monkeypatch.setattr(NetworkDiagnostics, '_probe_tcp',
                        staticmethod(lambda ip, port, timeout=3: probe(False)))
    ok, message, _ = NetworkDiagnostics.try_connect_with_diagnostics(
        '192.168.1.10', 445, 'u', 'p')
    assert ok is False
    assert 'SMB' in message
