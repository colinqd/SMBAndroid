import socket
import struct
import json
import threading
from typing import Dict, Optional, Tuple


class NetworkDiagnostics:
    
    @staticmethod
    def ping_host(ip: str, timeout: int = 3) -> Dict:
        try:
            socket.setdefaulttimeout(timeout)
            s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            start_time = socket.time.time() if hasattr(socket, 'time') else 0
            
            result = s.connect_ex((ip, 445))
            s.close()
            
            if result == 0:
                return {"reachable": True, "message": "主机可达"}
            else:
                return {"reachable": False, "message": "主机不可达或端口被阻止"}
        except socket.timeout:
            return {"reachable": False, "message": "连接超时"}
        except Exception as e:
            return {"reachable": False, "message": f"检测失败: {str(e)}"}
        finally:
            socket.setdefaulttimeout(None)
    
    @staticmethod
    def check_port(ip: str, port: int, timeout: int = 3) -> Dict:
        try:
            socket.setdefaulttimeout(timeout)
            s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            result = s.connect_ex((ip, port))
            s.close()
            
            if result == 0:
                return {"open": True, "message": f"端口 {port} 开放"}
            else:
                return {"open": False, "message": f"端口 {port} 关闭或被阻止"}
        except socket.timeout:
            return {"open": False, "message": "端口检测超时"}
        except Exception as e:
            return {"open": False, "message": f"端口检测失败: {str(e)}"}
        finally:
            socket.setdefaulttimeout(None)
    
    @staticmethod
    def get_local_network_info() -> Dict:
        try:
            hostname = socket.gethostname()
            
            local_ip = None
            try:
                s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                s.connect(("8.8.8.8", 80))
                local_ip = s.getsockname()[0]
                s.close()
            except Exception:
                pass
            
            if not local_ip or local_ip == "127.0.0.1":
                try:
                    local_ip = socket.gethostbyname(hostname)
                except Exception:
                    pass
            
            if not local_ip or local_ip == "127.0.0.1":
                try:
                    for interface in socket.getaddrinfo(hostname, None):
                        addr = interface[4][0]
                        if addr and not addr.startswith("127.") and ":" not in addr:
                            local_ip = addr
                            break
                except Exception:
                    pass
            
            if not local_ip:
                local_ip = "127.0.0.1"
            
            parts = local_ip.split('.')
            if len(parts) == 4:
                network_prefix = '.'.join(parts[:3])
                return {
                    "hostname": hostname,
                    "local_ip": local_ip,
                    "network_prefix": network_prefix,
                    "subnet": f"{network_prefix}.0/24"
                }
            return {"hostname": hostname, "local_ip": local_ip}
        except Exception as e:
            return {"error": str(e)}
    
    @staticmethod
    def check_cross_subnet(target_ip: str) -> Dict:
        local_info = NetworkDiagnostics.get_local_network_info()
        
        if "error" in local_info:
            return {"cross_subnet": False, "message": "无法获取本地网络信息"}
        
        local_ip = local_info.get("local_ip", "")
        local_prefix = local_info.get("network_prefix", "")
        
        if not local_prefix:
            return {"cross_subnet": False, "message": "无法确定本地网段"}
        
        target_parts = target_ip.split('.')
        local_parts = local_prefix.split('.')
        
        if len(target_parts) != 4 or len(local_parts) != 3:
            return {"cross_subnet": False, "message": "IP地址格式无效"}
        
        target_prefix = '.'.join(target_parts[:3])
        
        if target_prefix == local_prefix:
            return {
                "cross_subnet": False,
                "message": "同一网段",
                "local_subnet": f"{local_prefix}.0/24",
                "target_subnet": f"{target_prefix}.0/24"
            }
        else:
            return {
                "cross_subnet": True,
                "message": "跨网段连接",
                "local_subnet": f"{local_prefix}.0/24",
                "target_subnet": f"{target_prefix}.0/24",
                "suggestion": "请确保路由器已配置跨网段路由，或检查防火墙设置"
            }
    
    @staticmethod
    def full_diagnostics(target_ip: str, port: int = 445) -> str:
        results = {}
        
        results["local_info"] = NetworkDiagnostics.get_local_network_info()
        
        results["subnet_check"] = NetworkDiagnostics.check_cross_subnet(target_ip)
        
        results["host_reachable"] = NetworkDiagnostics.ping_host(target_ip)
        
        results["port_check"] = NetworkDiagnostics.check_port(target_ip, port)
        
        recommendations = []
        if not results["host_reachable"].get("reachable", False):
            if results["subnet_check"].get("cross_subnet", False):
                recommendations.append("跨网段连接失败，请检查:")
                recommendations.append("1. 路由器是否配置了跨网段路由")
                recommendations.append("2. 防火墙是否允许 SMB 流量 (端口 445)")
                recommendations.append("3. 目标服务器是否在线")
            else:
                recommendations.append("同网段连接失败，请检查:")
                recommendations.append("1. 目标 IP 是否正确")
                recommendations.append("2. 目标服务器是否在线")
                recommendations.append("3. 本地网络连接是否正常")
        elif not results["port_check"].get("open", False):
            recommendations.append("主机可达但 SMB 端口关闭，请检查:")
            recommendations.append("1. 目标服务器 SMB 服务是否启动")
            recommendations.append("2. 防火墙是否开放端口 445")
            recommendations.append("3. SMB 服务端口配置 (默认 445)")
        else:
            recommendations.append("网络检测通过，可以尝试连接")
        
        results["recommendations"] = recommendations
        
        return json.dumps(results, ensure_ascii=False, indent=2)
    
    @staticmethod
    def try_connect_with_diagnostics(
        server_ip: str,
        port: int,
        username: str,
        password: str,
        timeout: int = 30
    ) -> Tuple[bool, str, Optional[Dict]]:
        diagnostics = {}
        
        subnet_result = NetworkDiagnostics.check_cross_subnet(server_ip)
        diagnostics["subnet"] = subnet_result
        
        port_result = NetworkDiagnostics.check_port(server_ip, port, timeout=5)
        diagnostics["port"] = port_result
        
        if not port_result.get("open", False):
            if subnet_result.get("cross_subnet", False):
                return False, "跨网段连接: 端口不可达，请检查路由和防火墙配置", diagnostics
            else:
                return False, "端口不可达，请检查 SMB 服务是否运行", diagnostics
        
        return True, "网络检测通过", diagnostics
