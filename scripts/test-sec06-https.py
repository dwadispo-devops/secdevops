"""SEC06 local TLS/entrypoint/browser checks, using disposable fixtures only.

Build dwadispo-frontend:sec06-local first. Requires OpenSSL, Node, Chrome and
playwright-core (SEC06_PLAYWRIGHT_MODULE and SEC06_CHROME can specify locations).
No production stack is started; only loopback ports 8088/8443 are published.
"""
import importlib.util
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import ssl
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import uuid

ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("sec06_nginx", ROOT / "scripts/test-sec06-nginx.py")
helpers = importlib.util.module_from_spec(spec)
spec.loader.exec_module(helpers)
docker, check = helpers.docker, helpers.check


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def main():
    image = "dwadispo-frontend:sec06-local"
    prefix = "sec06-tls-" + uuid.uuid4().hex[:8]
    containers, networks = [], []
    with tempfile.TemporaryDirectory(prefix="sec06-tls-") as temp:
        directory = Path(temp)
        certs = directory / "certs"
        subprocess.run([sys.executable, str(ROOT / "scripts/sec06-dev-certificate.py"),
                        "--directory", str(certs)], check=True)
        empty_env = directory / "empty.env"
        empty_env.write_text("", encoding="utf-8")
        env = os.environ.copy()
        env.update({key: "local-validation-placeholder" for key in
                    ["DB_USER", "DB_PASSWORD", "JWT_SECRET", "INTERNAL_API_TOKEN", "PRESCRIPTION_IMAGE_KEY"]})
        env["SEC06_TLS_DIR"] = str(certs)
        config = subprocess.run(["docker", "compose", "--env-file", str(empty_env),
                                 "-f", "docker-compose.yaml", "-f", "docker-compose.sec06.yaml",
                                 "config", "--format", "json"], cwd=ROOT, env=env, check=True,
                                capture_output=True, text=True)
        services = json.loads(config.stdout)["services"]
        for name, service in services.items():
            ports = service.get("ports", [])
            if name == "https-entrypoint":
                check(len(ports) == 2 and all(p["host_ip"] == "127.0.0.1" for p in ports), "Loopback edge ports only")
            else:
                check(not ports, "Internal service must not publish ports: " + name)
        check(services["api-gateway"]["environment"]["SPRING_PROFILES_ACTIVE"] == "default", "No dev CORS in secure mode")
        check(services["api-gateway"]["environment"]["CORS_ALLOWED_ORIGINS"] == "", "Same-origin secure mode")
        print("PASS: merged secure Compose publishes only the HTTPS entrypoint on loopback")

        stub = directory / "stub.conf"
        stub.write_text('''server {
  listen 8080;
  client_max_body_size 6m;
  location /api/error { return 401; }
  location / { return 200 "$http_x_real_ip|$http_x_forwarded_for|$http_x_forwarded_proto|$http_host"; }
}
''', encoding="utf-8")
        try:
            for suffix in ("-backend", "-ingress"):
                network = prefix + suffix
                docker("network", "create", network)
                networks.append(network)
            backend, ingress = networks
            upstream, edge, frontend = prefix + "-upstream", prefix + "-edge", prefix + "-frontend"
            docker("run", "-d", "--name", upstream, "--network", backend, "--network-alias", "api-gateway",
                   "--mount", f"type=bind,src={stub},dst=/etc/nginx/conf.d/default.conf,readonly",
                   "--entrypoint", "nginx", image, "-g", "daemon off;")
            containers.append(upstream)
            docker("run", "-d", "--name", edge, "--network", ingress, "--network-alias", "https-entrypoint",
                   "--user", "0:0", "-p", "127.0.0.1:8088:8080", "-p", "127.0.0.1:8443:8443",
                   "--mount", f"type=bind,src={ROOT / 'infra/sec06/https-entrypoint.conf'},dst=/etc/nginx/conf.d/default.conf,readonly",
                   "--mount", f"type=bind,src={certs},dst=/etc/nginx/dev-tls,readonly",
                   "--entrypoint", "nginx", image, "-g", "daemon off;")
            containers.append(edge)
            # Use production defaults; restart the same fixture frontend for quota isolation below.
            docker("create", "--name", frontend, "--network", ingress, "--network-alias", "frontend",
                   "-e", "SEC06_TRUSTED_PROXY=https-entrypoint", image)
            containers.append(frontend)
            docker("network", "connect", backend, frontend)
            docker("start", frontend)

            context = ssl.create_default_context(cafile=str(certs / "localhost.crt"))
            opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect(),
                                                  urllib.request.HTTPSHandler(context=context))

            def request(path="/", secure=True, headers=None, data=None, method=None):
                # IPv4 avoids slow localhost IPv6 fallback on some Windows hosts.
                # TLS still verifies the certificate against its 127.0.0.1 SAN.
                base = "https://127.0.0.1:8443" if secure else "http://127.0.0.1:8088"
                request_headers = {"Host": "dwadispo.localhost:8443"}
                request_headers.update(headers or {})
                req = urllib.request.Request(base + path, headers=request_headers, data=data, method=method)
                try:
                    response = opener.open(req, timeout=5)
                except urllib.error.HTTPError as error:
                    response = error
                with response:
                    return response.status, response.headers, response.read().decode()

            for _ in range(60):
                try:
                    if request()[0] == 200:
                        break
                except (OSError, urllib.error.URLError):
                    pass
                time.sleep(0.2)
            else:
                raise AssertionError("TLS fixture failed: " + docker("logs", edge) + docker("logs", frontend))
            docker("exec", edge, "nginx", "-t")
            docker("exec", frontend, "nginx", "-t")
            status, headers, _ = request("/scan?test=local&n=1", secure=False, headers={"Host": "untrusted.invalid"})
            check(status == 308 and headers["Location"] == "https://dwadispo.localhost:8443/scan?test=local&n=1", "Safe HTTP redirect preserves URI")
            check(headers.get("Strict-Transport-Security") is None, "No HSTS over HTTP")
            for path, expected in (("/", 200), ("/api/error", 401)):
                status, headers, _ = request(path)
                check(status == expected and headers.get_all("Strict-Transport-Security") == ["max-age=300"], "HSTS once on HTTPS including errors")
            status, _, body = request("/api/identity", headers={"X-Forwarded-For": "198.51.100.1", "X-Forwarded-Proto": "http"})
            identity = body.split("|")
            check(status == 200 and identity[0] == identity[1] and identity[0] != "198.51.100.1", "Edge sanitizes client identity")
            check(identity[2:] == ["https", "dwadispo.localhost:8443"], "HTTPS scheme and original port reach Gateway")
            check(request("/api/upload", data=b"x" * (2 * 1024 * 1024))[0] == 200, "Upload over 1 MiB survives both proxies")
            # Concurrent local burst avoids TLS handshake time replenishing the bucket.
            with ThreadPoolExecutor(max_workers=12) as pool:
                statuses = list(pool.map(lambda i: request("/api/auth/login",
                    headers={"X-Forwarded-For": f"198.51.100.{i+1}"}, data=b"{}")[0], range(12)))
            check(200 in statuses and 429 in statuses, "Auth quota through HTTPS cannot be bypassed with XFF")
            status, headers, _ = request("/api/auth/login", data=b"{}")
            check(status == 429 and headers.get_all("Strict-Transport-Security") == ["max-age=300"], "HSTS on rate limited HTTPS response")
            check(headers.get("Retry-After") == "6", "Retry-After through TLS edge")
            check(request("/api/auth/login", method="OPTIONS")[0] == 200, "OPTIONS exempt through TLS edge")
            check(request()[0] == 200, "Static/health path survives API limiting")
            for name in (frontend, upstream):
                check(not json.loads(docker("inspect", name))[0]["HostConfig"]["PortBindings"], "No internal fixture ports published")
            print("PASS: verified localhost certificate, 308, HTTPS-only HSTS, forwarding, uploads, quota and health")

            browser_env = os.environ.copy()
            browser_env.setdefault("SEC06_CHROME", "C:/Program Files/Google/Chrome/Application/chrome.exe" if os.name == "nt" else "")
            subprocess.run(["node", str(ROOT / "scripts/test-sec06-browser.cjs")], env=browser_env, check=True, cwd=ROOT)
        finally:
            for name in reversed(containers):
                docker("rm", "-f", name)
            for network in reversed(networks):
                docker("network", "rm", network)


if __name__ == "__main__":
    main()
