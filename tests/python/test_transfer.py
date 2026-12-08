# -*- coding: utf-8 -*-
"""可取消传输核心机制测试（对应 P0-01）。

验证点：
1. TransferState 能正确记录进度与取消标志
2. 取消后，写入包装器在下一次写块时抛 TransferCancelled
3. 取消后，读取包装器在下一次读块时抛 TransferCancelled
4. 取消不会影响已写入的数据（断点续传依赖这个特性）
"""
import io

import pytest

from connection import CancellableReader, CancellableWriter, TransferCancelled, TransferState


class FakeFile(object):
    def __init__(self, initial=b''):
        self.buffer = io.BytesIO(initial)
        self.flushes = 0

    def write(self, data):
        return self.buffer.write(data)

    def read(self, size=-1):
        return self.buffer.read(size)

    def flush(self):
        self.flushes += 1

    def tell(self):
        return self.buffer.tell()

    def seek(self, offset, whence=0):
        return self.buffer.seek(offset, whence)


@pytest.fixture()
def state():
    return TransferState()


def test_state_begin_and_snapshot(state):
    state.begin('download', 'a.bin', total=1000, already=200)
    snap = state.snapshot()
    assert snap['active'] is True
    assert snap['kind'] == 'download'
    assert snap['name'] == 'a.bin'
    assert snap['total'] == 1000
    assert snap['transferred'] == 200
    assert snap['cancelled'] is False


def test_state_progress_accumulates(state):
    state.begin('download', 'a.bin', total=100)
    state.progress(30)
    state.progress(70)
    assert state.snapshot()['transferred'] == 100


def test_cancel_only_when_active(state):
    assert state.cancel() is False
    state.begin('download', 'a.bin', total=10)
    assert state.cancel() is True
    assert state.is_cancelled() is True


def test_begin_resets_cancelled_flag(state):
    state.begin('download', 'a.bin', total=10)
    state.cancel()
    state.begin('upload', 'b.bin', total=20)
    assert state.is_cancelled() is False
    assert state.snapshot()['kind'] == 'upload'


def test_writer_writes_and_reports_progress(state):
    target = FakeFile()
    writer = CancellableWriter(target, state)
    state.begin('download', 'a.bin', total=8)

    writer.write(b'1234')
    writer.write(b'5678')

    assert target.buffer.getvalue() == b'12345678'
    assert state.snapshot()['transferred'] == 8


def test_writer_stops_at_chunk_boundary_after_cancel(state):
    target = FakeFile()
    writer = CancellableWriter(target, state)
    state.begin('download', 'a.bin', total=16)

    writer.write(b'1234')
    state.cancel()

    with pytest.raises(TransferCancelled):
        writer.write(b'5678')

    # 已写的 4 字节必须保留，断点续传才能从正确偏移继续
    assert target.buffer.getvalue() == b'1234'


def test_writer_does_not_close_underlying_file(state):
    target = FakeFile()
    writer = CancellableWriter(target, state)
    state.begin('download', 'a.bin', total=4)
    writer.write(b'1234')
    writer.close()
    # 底层文件仍可用（由 with 语句负责关闭）
    writer.flush()
    assert target.flushes == 1


def test_reader_reports_progress(state):
    source = FakeFile(b'abcdefgh')
    reader = CancellableReader(source, state)
    state.begin('upload', 'a.bin', total=8)

    assert reader.read(3) == b'abc'
    assert reader.read(5) == b'defgh'
    assert state.snapshot()['transferred'] == 8


def test_reader_raises_after_cancel(state):
    source = FakeFile(b'abcdefgh')
    reader = CancellableReader(source, state)
    state.begin('upload', 'a.bin', total=8)

    reader.read(2)
    state.cancel()

    with pytest.raises(TransferCancelled):
        reader.read(2)


def test_manager_exposes_cancel_and_state():
    from connection import SMBConnectionManager

    m = SMBConnectionManager()
    assert m.is_transferring() is False
    # 无进行中传输时下发取消应返回 False，不会污染下一次传输
    assert m.cancel_transfer() is False
    assert '"active": false' in m.get_transfer_state_json()
