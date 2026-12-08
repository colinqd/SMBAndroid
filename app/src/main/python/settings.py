import os
import json
from typing import Dict, Optional

try:
    from com.chaquo.python import Python as ChaquoPython
    HAS_CHAQUO = True
except ImportError:
    HAS_CHAQUO = False
    ChaquoPython = None

# 密文显式前缀：只有带此前缀的值才会被当作密文解密。
# 这样就不再需要用「Base64 解码后长度 > 12」这种猜测方式判断是否为密文。
ENCRYPTED_PREFIX = "enc:v1:"

_crypto_helper = None


def _get_crypto_helper():
    global _crypto_helper
    if _crypto_helper is not None:
        return _crypto_helper

    if HAS_CHAQUO:
        try:
            from org.smbclient.app import CryptoHelper
            _crypto_helper = CryptoHelper
            return _crypto_helper
        except Exception as e:
            print("加载 CryptoHelper 失败: %s" % e)
    return None


def encrypt_value(value):
    """加密一个值。返回带前缀的密文；空值返回空串；失败返回 None。

    返回 None 与空串严格区分：None 表示「加密不可用」，调用方据此保留明文，
    而不是把明文当成密文写入磁盘。
    """
    if value is None:
        return ""
    value = str(value)
    if not value:
        return ""
    if value.startswith(ENCRYPTED_PREFIX):
        return value

    helper = _get_crypto_helper()
    if helper is None:
        print("加密不可用: CryptoHelper 未加载")
        return None

    try:
        encrypted = helper.encrypt(value)
    except Exception as e:
        print("加密失败: %s" % e)
        return None

    if not encrypted:
        print("加密失败: CryptoHelper 返回空结果")
        return None

    return ENCRYPTED_PREFIX + str(encrypted)


def decrypt_value(value):
    """解密一个值。返回明文；空值返回空串；失败返回 None。

    失败时绝不得返回空串，否则会把用户密码静默改写成空密码。
    """
    if value is None:
        return ""
    value = str(value)
    if not value:
        return ""

    raw = value[len(ENCRYPTED_PREFIX):] if value.startswith(ENCRYPTED_PREFIX) else value

    helper = _get_crypto_helper()
    if helper is None:
        print("解密不可用: CryptoHelper 未加载")
        return None

    try:
        plain = helper.decrypt(raw)
    except Exception as e:
        print("解密失败: %s" % e)
        return None

    if plain is None or plain == "":
        print("解密失败: CryptoHelper 返回空结果")
        return None

    return str(plain)


class Settings:
    CONFIG_FILE = "servers.json"
    _config_path = None  # type: Optional[str]
    ENCRYPTED_FIELDS = ['password']

    @staticmethod
    def get_config_path() -> str:
        if Settings._config_path:
            return Settings._config_path

        if HAS_CHAQUO:
            try:
                context = ChaquoPython.getPlatform().getApplication()
                if context:
                    files_dir = context.getFilesDir()
                    Settings._config_path = os.path.join(str(files_dir.getAbsolutePath()), Settings.CONFIG_FILE)
                    return Settings._config_path
            except Exception as e:
                print("获取Android路径失败: %s" % e)

        # 应用私有目录足够使用，不再回退到需要存储权限的外部存储
        from pathlib import Path
        Settings._config_path = str(Path.cwd() / Settings.CONFIG_FILE)
        return Settings._config_path

    @staticmethod
    def _encrypt_connection_data(data: Dict) -> Dict:
        """加密敏感字段。加密不可用时保留明文且不写加密标记，保证下次仍可读回。"""
        encrypted_data = data.copy()
        for field in Settings.ENCRYPTED_FIELDS:
            raw = encrypted_data.get(field)
            if raw is None or raw == "":
                encrypted_data.pop('%s_encrypted' % field, None)
                continue

            plain = str(raw)
            if plain.startswith(ENCRYPTED_PREFIX):
                encrypted_data[field] = plain
                encrypted_data['%s_encrypted' % field] = True
                continue

            encrypted = encrypt_value(plain)
            if encrypted:
                encrypted_data[field] = encrypted
                encrypted_data['%s_encrypted' % field] = True
            else:
                # 关键：加密失败时保留原文，并清掉加密标记，避免下次解密失败导致密码丢失
                print("警告: 字段 %s 加密失败，以明文保存" % field)
                encrypted_data[field] = plain
                encrypted_data.pop('%s_encrypted' % field, None)
        return encrypted_data

    @staticmethod
    def _decrypt_connection_data(data: Dict) -> Dict:
        """解密敏感字段。只有带前缀或带加密标记的值才解密，失败时保留原值。"""
        decrypted_data = data.copy()
        for field in Settings.ENCRYPTED_FIELDS:
            raw = decrypted_data.get(field)
            if raw is None or raw == "":
                decrypted_data.pop('%s_encrypted' % field, None)
                continue

            text = str(raw)
            has_prefix = text.startswith(ENCRYPTED_PREFIX)
            marked = bool(decrypted_data.get('%s_encrypted' % field))
            if not has_prefix and not marked:
                # 明文（旧版数据或加密不可用时的降级保存）
                decrypted_data.pop('%s_encrypted' % field, None)
                continue

            plain = decrypt_value(text)
            if plain is None:
                # 关键：解密失败不回空，保留原值并标记，让用户仍可手动修正
                print("警告: 字段 %s 解密失败，保留原值" % field)
                decrypted_data['%s_decrypt_failed' % field] = True
            else:
                decrypted_data[field] = plain
            decrypted_data.pop('%s_encrypted' % field, None)
        return decrypted_data

    @staticmethod
    def load_servers() -> Dict:
        try:
            config_path = Settings.get_config_path()
            if os.path.exists(config_path):
                with open(config_path, "r", encoding="utf-8") as f:
                    data = json.load(f)

                decrypted_data = {}
                for name, conn_data in data.items():
                    decrypted_data[name] = Settings._decrypt_connection_data(conn_data)
                return decrypted_data
        except json.JSONDecodeError as e:
            print("配置文件格式错误: %s" % e)
        except Exception as e:
            print("加载配置失败: %s" % e)
        return {}

    @staticmethod
    def save_servers(servers: Dict) -> bool:
        try:
            config_path = Settings.get_config_path()
            config_dir = os.path.dirname(config_path)
            if config_dir and not os.path.exists(config_dir):
                os.makedirs(config_dir, exist_ok=True)

            encrypted_servers = {}
            for name, conn_data in servers.items():
                encrypted_servers[name] = Settings._encrypt_connection_data(conn_data)

            with open(config_path, "w", encoding="utf-8") as f:
                json.dump(encrypted_servers, f, ensure_ascii=False, indent=2)
            return True
        except PermissionError as e:
            print("权限不足，无法保存配置: %s" % e)
            return False
        except Exception as e:
            print("保存配置失败: %s" % e)
            return False
