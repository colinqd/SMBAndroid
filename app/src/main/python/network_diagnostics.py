import socket
import json
from typing import Dict, Tuple


class NetworkDiagnostics:
    """SMB 连接前的网络诊断。

    设计要点：所有连通性判断都走同一个 TCP 探测函数 ``_probe_tcp``。
    旧版把同一件事做了两遍（ping_host 与 check_port 各自对 445 建连），
    不仅多一次超时等待，也会因两次探测结果不一致给出矛盾结论
    （例如“主机可达”但“端口关闭”）。
    """

    SMB_PORT = 445

    # ------------------------------------------------------------------
    # 底层探测
    # ------------------------------------------------------------------

    @staticmethod
    def _probe_tcp(ip: str, port: int, timeout: int = 3) -> Dict:
        """对 ip:port 做一次 TCP 连接探测。

        @return {"open": bool, "timeout": bool, "message": str}
        """
        previous = socket.getdefaulttimeout()
        socket.setdefaulttimeout(timeout)
        sock = None
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            code = sock.connect_ex((ip, port))
            if code == 0:
                return {"open": True, "timeout": False,
                        "message": "端口 %d 开放" % port}
            return {"open": False, "timeout": False,
                    "message": "端口 %d 关闭或被阻止" % port}
        except socket.timeout:
            return {"open": False, "timeout": True, "message": "连接超时"}
        except OSError as e:
            return {"open": False, "timeout": False, "message": "检测失败: %s" % e}
        finally:
            if sock is not None:
                try:
                    sock.close()
                except OSError:
                    pass
            socket.setdefaulttimeout(previous)

    # ------------------------------------------------------------------
    # 对外接口（保持历史签名不变）
    # ------------------------------------------------------------------

    @staticmethod
    def ping_host(ip: str, timeout: int = 3) -> Dict:
        """主机可达性。

        与 check_port 共用同一探测（原先各写一份），只是把结果语义从
        「端口开放」翻译为「主机可达」。
        """
        probe = NetworkDiagnostics._probe_tcp(ip, NetworkDiagnostics.SMB_PORT, timeout)
        if probe["open"]:
            return {"reachable": True, "message": "主机可达"}
        if probe["timeout"]:
            return {"reachable": False, "message": "连接超时"}
        return {"reachable": False, "message": "主机不可达或端口被阻止"}

    @staticmethod
    def check_port(ip: str, port: int, timeout: int = 3) -> Dict:
        probe = NetworkDiagnostics._probe_tcp(ip, port, timeout)
        return {"open": probe["open"], "message": probe["message"]}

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
                    "subnet": "%s.0/24" % network_prefix,
                }
            return {"hostname": hostname, "local_ip": local_ip}
        except Exception as e:
            return {"error": str(e)}

    @staticmethod
    def check_cross_subnet(target_ip: str) -> Dict:
        local_info = NetworkDiagnostics.get_local_network_info()

        if "error" in local_info:
            return {"cross_subnet": False, "message": "无法获取本地网络信息"}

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
                "local_subnet": "%s.0/24" % local_prefix,
                "target_subnet": "%s.0/24" % target_prefix,
            }
        return {
            "cross_subnet": True,
            "message": "跨网段连接",
            "local_subnet": "%s.0/24" % local_prefix,
            "target_subnet": "%s.0/24" % target_prefix,
            "suggestion": "请确保路由器已配置跨网段路由，或检查防火墙设置",
        }

    @staticmethod
    def full_diagnostics(target_ip: str, port: int = SMB_PORT) -> str:
        """完整诊断。只对目标做一次 TCP 探测，结果同时用于两个字段。"""
        subnet = NetworkDiagnostics.check_cross_subnet(target_ip)
        probe = NetworkDiagnostics._probe_tcp(target_ip, port)

        results = {
            "local_info": NetworkDiagnostics.get_local_network_info(),
            "subnet_check": subnet,
            "host_reachable": {
                "reachable": probe["open"],
                "message": "主机可达" if probe["open"]
                           else ("连接超时" if probe["timeout"]
                                 else "主机不可达或端口被阻止"),
            },
            "port_check": {
                "open": probe["open"],
                "message": probe["message"],
            },
        }

        recommendations = []
        if probe["open"]:
            recommendations.append("网络检测通过，可以尝试连接")
        elif subnet.get("cross_subnet", False):
            recommendations.append("跨网段连接失败，请检查:")
            recommendations.append("1. 路由器是否配置了跨网段路由")
            recommendations.append("2. 防火墙是否允许 SMB 流量 (端口 %d)" % port)
            recommendations.append("3. 目标服务器是否在线")
        else:
            recommendations.append("同网段连接失败，请检查:")
            recommendations.append("1. 目标 IP 是否正确")
            recommendations.append("2. 目标服务器是否在线")
            recommendations.append("3. SMB 服务是否启动 (端口 %d)" % port)
            recommendations.append("4. 防火墙是否开放端口 %d" % port)

        results["recommendations"] = recommendations
        return json.dumps(results, ensure_ascii=False, indent=2)

    @staticmethod
    def try_connect_with_diagnostics(server_ip: str, port: int, username: str,
                                     password: str, timeout: int = 30) -> Tuple[bool, str, Dict]:
        """连接前的快速预检：先看网段，再做一次端口探测。"""
        diagnostics = {}

        subnet = NetworkDiagnostics.check_cross_subnet(server_ip)
        diagnostics["subnet"] = subnet

        probe = NetworkDiagnostics._probe_tcp(server_ip, port, timeout=min(timeout, 5))
        diagnostics["port"] = {"open": probe["open"], "message": probe["message"]}

        if not probe["open"]:
            if subnet.get("cross_subnet", False):
                return False, "跨网段连接: 端口不可达，请检查路由和防火墙配置", diagnostics
            return False, "端口不可达，请检查 SMB 服务是否运行", diagnostics

        return True, "网络检测通过", diagnostics
