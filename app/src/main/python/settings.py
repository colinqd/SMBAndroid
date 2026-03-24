import os
import json
from typing import Dict, Optional

try:
    from com.chaquo.python import Python as ChaquoPython
    HAS_CHAQUO = True
except ImportError:
    HAS_CHAQUO = False
    ChaquoPython = None

try:
    from android.os import Environment
    HAS_ANDROID = True
except ImportError:
    HAS_ANDROID = False
    Environment = None

try:
    from java.io import File
    HAS_JAVA = True
except ImportError:
    HAS_JAVA = False
    File = None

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
            print(f"加载 CryptoHelper 失败: {str(e)}")
    return None

def encrypt_value(value: str) -> str:
    if not value:
        return value
    helper = _get_crypto_helper()
    if helper:
        try:
            return helper.encrypt(value)
        except Exception as e:
            print(f"加密失败: {str(e)}")
    return value

def decrypt_value(value: str) -> str:
    if not value:
        return value
    helper = _get_crypto_helper()
    if helper:
        try:
            if helper.isEncrypted(value):
                return helper.decrypt(value)
        except Exception as e:
            print(f"解密失败: {str(e)}")
    return value


class Settings:
    CONFIG_FILE = "servers.json"
    _config_path: Optional[str] = None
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
                print(f"获取Android路径失败: {str(e)}")
        
        if HAS_ANDROID and HAS_JAVA:
            try:
                storage = Environment.getExternalStorageDirectory().getAbsolutePath()
                config_dir = os.path.join(str(storage), "SMBClient")
                os.makedirs(config_dir, exist_ok=True)
                Settings._config_path = os.path.join(config_dir, Settings.CONFIG_FILE)
                return Settings._config_path
            except Exception as e:
                print(f"获取外部存储路径失败: {str(e)}")
        
        Settings._config_path = Settings.CONFIG_FILE
        return Settings._config_path

    @staticmethod
    def _encrypt_connection_data(data: Dict) -> Dict:
        encrypted_data = data.copy()
        for field in Settings.ENCRYPTED_FIELDS:
            if field in encrypted_data and encrypted_data[field]:
                encrypted_data[field] = encrypt_value(str(encrypted_data[field]))
                encrypted_data[f'{field}_encrypted'] = True
        return encrypted_data

    @staticmethod
    def _decrypt_connection_data(data: Dict) -> Dict:
        decrypted_data = data.copy()
        for field in Settings.ENCRYPTED_FIELDS:
            if field in decrypted_data and decrypted_data.get(f'{field}_encrypted'):
                decrypted_data[field] = decrypt_value(str(decrypted_data[field]))
                if f'{field}_encrypted' in decrypted_data:
                    del decrypted_data[f'{field}_encrypted']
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
            print(f"配置文件格式错误: {str(e)}")
        except Exception as e:
            print(f"加载配置失败: {str(e)}")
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
            print(f"权限不足，无法保存配置: {str(e)}")
            return False
        except Exception as e:
            print(f"保存配置失败: {str(e)}")
            return False
