"""验证生产 Compose 渲染结果。默认使用合成变量，不访问 Docker 守护进程。"""
import argparse
import ipaddress
import json
import os
from pathlib import Path
import re
import subprocess
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from release.admission import approved, rollback_inputs

ROOT = Path(__file__).resolve().parents[2] / "eagle-services"
PORTS = {"gateway": (8080, 18080), "auth": (9090, 19090), "system": (8082, 18082)}


def require(condition, message):
    if not condition:
        sys.exit(message)


def render(env_file=None, monitoring=False):
    env = dict(os.environ)
    if not env_file:
        env = {key: env[key] for key in ("PATH", "HOME", "DOCKER_CONFIG") if key in env}
        env.update(CONSUL_INSTANCE_IP="10.20.0.11", CONSUL_HOST="10.20.0.21",
                   CONSUL_TOKEN="fixture", GRAFANA_ADMIN_PASSWORD="fixture", JWT_KEYSTORE_FILE="/tmp/fixture.p12",
                   GATEWAY_TRUSTED_PROXIES=r"10\.20\.0\.10", AUTH_MANAGEMENT_PORT="19191")
        for name in PORTS:
            env[name.upper() + "_IMAGE"] = "example.invalid/team/" + name
            env[name.upper() + "_SHA256"] = "a" * 64
    command = ["docker", "compose", "--env-file", env_file or os.devnull,
               "-f", ROOT / "docker-compose.prod.yml"]
    if monitoring:
        command.extend(["-f", ROOT / "docker-compose.observability.yml", "--profile", "tracing"])
    # 不向日志打印含凭据的渲染结果。
    result = subprocess.run(command + ["config", "--format", "json"], env=env,
                            stdout=subprocess.PIPE, check=True)
    return json.loads(result.stdout)["services"]


def verify(services, live_config, manifest=None):
    bindings = set()
    for name, (business_port, management_port) in PORTS.items():
        service = services[name]
        if live_config:
            require(manifest and service["image"] == manifest["images"][name]["ref"],
                    f"{name} 部署摘要与批准清单不一致")
        config = service["environment"]
        ip = ipaddress.ip_address(config["CONSUL_INSTANCE_IP"])
        require(any(ip in ipaddress.ip_network(cidr) for cidr in
                    ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")), "需要 RFC1918 应用机内网地址")
        require(not service.get("build") and re.fullmatch(r".+@sha256:[a-f0-9]{64}", service["image"]),
                f"{name} 必须使用已发布的镜像摘要")
        require(config["SPRING_PROFILES_ACTIVE"] == "prod", f"{name} 必须使用 prod")
        ports = {(item["host_ip"], int(item["published"]), item["target"]) for item in service["ports"]}
        expected = {int(config[k]) for k in ("SERVER_PORT", "MANAGEMENT_PORT")}
        require(len(expected) == 2 and ports == {(str(ip), port, port) for port in expected},
                f"{name} 业务和管理端口必须与注册地址匹配")
        require(not bindings.intersection(expected), f"{name} 端口与同机服务冲突")
        bindings.update(expected)
        require(config.get("SPRING_CONFIG_IMPORT") == "consul:" and config.get("CONSUL_DISCOVERY_ENABLED") == "true",
                f"{name} 需要启用生产配置与发现")
        if not live_config:
            require(int(config["SERVER_PORT"]) == business_port and int(config["MANAGEMENT_PORT"]) ==
                    (19191 if name == "auth" else management_port), f"{name} 默认或自定义端口未生效")
        probe = service["healthcheck"]["test"][-1]
        require("MANAGEMENT_PORT" in probe and "/actuator/health/readiness" in probe, f"{name} 就绪探针不匹配")
    if "grafana" in services:
        for name in ("grafana", "prometheus", "tempo"):
            require(all(port["host_ip"] == "127.0.0.1" for port in services[name]["ports"]),
                    f"{name} 仅允许本机访问")
    volumes = services["auth"]["volumes"]
    mount = next(v for v in volumes if v["target"] == "/etc/eagle/jwt-keystore.p12")
    require(mount["type"] == "bind" and mount.get("read_only") and not mount["bind"].get("create_host_path"),
            "密钥库必须只读挂载，禁止创建空目录")
    if live_config:
        require(Path(mount["source"]).is_file(), "本机缺少 JWT 密钥库文件")
    require(services["system"]["environment"]["EAGLE_STORAGE_TYPE"] == "minio", "生产必须使用共享存储")
    require(services["gateway"]["environment"]["GATEWAY_TRUSTED_PROXIES"] not in ("", ".*", "^.*$"),
            "必须限定可信前置代理范围")


def render_fullstack():
    overlay = ROOT.parent / "deploy/fullstack/compose.yml"
    env = {key: os.environ[key] for key in ("PATH", "HOME", "DOCKER_CONFIG") if key in os.environ}
    env.update(COMPOSE_PROJECT_NAME="eagle-fullstack", EAGLE_ADMIN_PASSWORD="fixture-admin-pass")
    command = ["docker", "compose", "--env-file", os.devnull,
               "-f", ROOT / "docker-compose.yml", "-f", overlay, "config", "--format", "json"]
    result = subprocess.run(command, env=env, stdout=subprocess.PIPE, check=True)
    return json.loads(result.stdout)["services"]


def verify_fullstack(services=None):
    overlay = ROOT.parent / "deploy/fullstack/compose.yml"
    if services is None:
        if not overlay.is_file():
            return
        services = render_fullstack()
    gateway_ports = services["gateway"].get("ports", [])
    require(len(gateway_ports) == 1 and gateway_ports[0].get("host_ip") == "127.0.0.1"
            and int(gateway_ports[0]["target"]) == 8080,
            "全栈联调 Compose 仅允许网关绑定 127.0.0.1:8080")
    for name in ("postgres", "redis", "consul", "rabbitmq", "auth", "system"):
        require(not services[name].get("ports"), f"全栈联调 Compose 不应向宿主机暴露 {name} 端口")
    for name, service in services.items():
        require(not service.get("container_name"), f"全栈联调 {name} 必须使用项目隔离的容器名称")
    for name in ("auth", "system", "gateway"):
        require(not services[name].get("build"), f"全栈联调 {name} 应加载本地 JAR")
        jar = next((v for v in services[name].get("volumes", []) if v.get("target") == "/app/application.jar"), None)
        require(jar is not None and jar.get("type") == "bind" and jar.get("read_only"),
                f"全栈联调 {name} 必须只读挂载 application.jar")
    require("EAGLE_OAUTH_REDIRECT_URIS" in services["auth"]["environment"]
            and "EAGLE_OAUTH_POST_LOGOUT_REDIRECT_URIS" in services["auth"]["environment"],
            "全栈联调 auth 缺少前端 OAuth2 回调地址配置")
    require("CORS_ALLOWED_ORIGINS" in services["gateway"]["environment"],
            "全栈联调 gateway 缺少前端 CORS 白名单配置")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--env-file", type=Path, help="在目标宿主机上检查真实配置及挂载文件")
    parser.add_argument("--approval", type=Path)
    parser.add_argument("--rollback", action="store_true", help="使用回退审批校验生产 Compose 回退配置")
    args = parser.parse_args()
    require(bool(args.env_file) == bool(args.approval), "真实配置必须同时提供 --env-file 和 --approval")
    if args.rollback:
        require(bool(args.approval), "回退校验必须提供 --approval")
        manifest, approval = rollback_inputs(args.approval, "services")
        require("docker" in approval, "回退审批未绑定 Docker 运行时")
    else:
        manifest = approved(args.approval, "services") if args.approval else None
    verify(render(args.env_file), bool(args.env_file), manifest)
    if not args.env_file:
        verify(render(monitoring=True), False)
        verify_fullstack()
    print("生产 Compose 配置校验通过")
