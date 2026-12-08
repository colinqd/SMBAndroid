# -*- coding: utf-8 -*-
"""网络诊断逻辑测试（对应 TESTPLAN PY-16 ~ PY-19）。"""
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


def test_full_diagnostics_has_recommendations(monkeypatch):
    monkeypatch.setattr(NetworkDiagnostics, 'get_local_network_info', staticmethod(lambda: {
        'hostname': 'phone', 'local_ip': '192.168.1.20',
        'network_prefix': '192.168.1', 'subnet': '192.168.1.0/24'}))
    monkeypatch.setattr(NetworkDiagnostics, 'ping_host',
                        staticmethod(lambda ip, timeout=3: {'reachable': True, 'message': 'ok'}))
    monkeypatch.setattr(NetworkDiagnostics, 'check_port',
                        staticmethod(lambda ip, port, timeout=3: {'open': True, 'message': 'ok'}))

    data = json.loads(NetworkDiagnostics.full_diagnostics('192.168.1.10'))
    assert data['recommendations']
    assert '通过' in data['recommendations'][0]


def test_full_diagnostics_reports_closed_port(monkeypatch):
    monkeypatch.setattr(NetworkDiagnostics, 'get_local_network_info', staticmethod(lambda: {
        'hostname': 'phone', 'local_ip': '192.168.1.20',
        'network_prefix': '192.168.1', 'subnet': '192.168.1.0/24'}))
    monkeypatch.setattr(NetworkDiagnostics, 'ping_host',
                        staticmethod(lambda ip, timeout=3: {'reachable': True, 'message': 'ok'}))
    monkeypatch.setattr(NetworkDiagnostics, 'check_port',
                        staticmethod(lambda ip, port, timeout=3: {'open': False, 'message': 'closed'}))

    data = json.loads(NetworkDiagnostics.full_diagnostics('192.168.1.10'))
    joined = ' '.join(data['recommendations'])
    assert '端口' in joined
