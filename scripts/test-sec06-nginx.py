"""Local SEC06 checks. Build dwadispo-frontend:sec06-local first; no application data used.

Runs only disposable containers on an isolated Docker network and loopback ports.
Requires Python 3 and Docker. Never removes volumes or existing containers.
"""
import json
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path


def docker(*args):
    result = subprocess.run(["docker", *args], text=True, capture_output=True)
    if result.returncode:
        raise RuntimeError(f"docker {' '.join(args[:2])}: {result.stderr}{result.stdout}")
    return result.stdout.strip()


def check(condition, message):
    if not condition:
        raise AssertionError(message)


def main():
    image = "dwadispo-frontend:sec06-local"
    prefix = "sec06-" + uuid.uuid4().hex[:10]
    network = prefix + "-net"
    containers = []
    network_created = False
    with tempfile.TemporaryDirectory(prefix="sec06-") as temp:
        stub = Path(temp) / "stub.conf"
        stub.write_text('''server {
    listen 8080;
    add_header X-Content-Type-Options "upstream-value" always;
    add_header X-Frame-Options "SAMEORIGIN" always;
    location /api/error { return 401; }
    location /api/upstream-limited {
        add_header Retry-After "17" always;
        return 429;
    }
    location / { return 200 "$http_x_real_ip|$http_x_forwarded_for|$http_authorization|$http_x_forwarded_proto|$http_forwarded|$http_x_forwarded_port|$http_x_forwarded_host|$http_x_forwarded_prefix"; }
}
''', encoding="utf-8")
        try:
            # Dedicated bridge: Docker Desktop does not publish ports on internal networks.
            docker("network", "create", network)
            network_created = True
            upstream = prefix + "-upstream"
            docker("run", "-d", "--name", upstream, "--network", network,
                   "--network-alias", "api-gateway", "--mount",
                   f"type=bind,src={stub},dst=/etc/nginx/conf.d/default.conf,readonly",
                   "--entrypoint", "nginx", image, "-g", "daemon off;")
            containers.append(upstream)

            def start_frontend(suffix, trusted=None):
                name = prefix + suffix
                args = ["run", "-d", "--name", name, "--network", network,
                        "-p", "127.0.0.1::8080", "-e", "SEC06_API_RATE=5r/s",
                        "-e", "SEC06_API_BURST=2", "-e", "SEC06_AUTH_RATE=1r/m",
                        "-e", "SEC06_AUTH_BURST=1"]
                if trusted:
                    args += ["-e", "SEC06_TRUSTED_PROXY=" + trusted]
                docker(*args, image)
                containers.append(name)
                state = json.loads(docker("inspect", name))[0]
                check(state["State"]["Running"], "Frontend exited: " + docker("logs", name))
                binding = state["NetworkSettings"]["Ports"]["8080/tcp"][0]
                base = "http://127.0.0.1:" + binding["HostPort"]
                for _ in range(50):
                    try:
                        if request(base, "/")[0] == 200:
                            break
                    except (OSError, urllib.error.URLError):
                        time.sleep(0.1)
                else:
                    raise AssertionError("Frontend did not start: " + docker("logs", name))
                print(docker("exec", name, "nginx", "-t"))
                return name, base

            # Ignore host proxy variables: every HTTP request must stay on loopback.
            opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

            def request(base, path, headers=None, method="GET"):
                req = urllib.request.Request(base + path, headers=headers or {}, method=method)
                try:
                    response = opener.open(req, timeout=5)
                except urllib.error.HTTPError as error:
                    response = error
                with response:
                    return response.status, response.headers, response.read().decode()

            name, base = start_frontend("-frontend")

            def security_headers(headers):
                for key, expected in {"X-Content-Type-Options": "nosniff", "X-Frame-Options": "DENY",
                        "Referrer-Policy": "strict-origin-when-cross-origin",
                        "Permissions-Policy": "geolocation=(self), camera=(), microphone=()"}.items():
                    check(headers.get_all(key) == [expected], "Missing or duplicated " + key)
                check(len(headers.get_all("Content-Security-Policy", [])) == 1, "CSP enforced")
                check(headers.get("Strict-Transport-Security") is None, "No HSTS on HTTP")
                check(headers.get("Content-Security-Policy-Report-Only") is None, "No obsolete report-only policy")

            security_headers(request(base, "/")[1])
            status, headers, body = request(base, "/api/identity", {
                "X-Forwarded-For": "198.51.100.1", "X-Real-IP": "198.51.100.2",
                "X-Forwarded-Proto": "https", "Forwarded": "proto=https;host=untrusted.example",
                "X-Forwarded-Port": "443", "X-Forwarded-Host": "untrusted.example",
                "X-Forwarded-Prefix": "/untrusted",
                "Authorization": "Bearer local-test-placeholder"})
            check(status == 200, "API forwarding")
            real_ip, forwarded, bearer, proto, raw_forwarded, port, host, path_prefix = body.split("|")
            check(real_ip == forwarded and real_ip not in {"198.51.100.1", "198.51.100.2"}, "Untrusted IP ignored")
            check(bearer == "Bearer local-test-placeholder", "Bearer preserved")
            check(proto == "http" and raw_forwarded == "" and port == "" and path_prefix == "" and host != "untrusted.example", "Untrusted forwarding metadata discarded")
            security_headers(headers)
            status, headers, _ = request(base, "/api/error")
            check(status == 401, "Backend status preserved")
            security_headers(headers)
            time.sleep(0.3)
            status, headers, _ = request(base, "/api/upstream-limited")
            check(status == 429 and headers.get_all("Retry-After") == ["17"], "Backend Retry-After preserved without duplication")
            security_headers(headers)
            print("PASS: static/API/error headers, Bearer, untrusted forwarding headers")

            time.sleep(0.7)
            statuses = [request(base, "/api/auth/login", {"X-Forwarded-For": f"198.51.100.{i + 1}"}, "POST")[0]
                        for i in range(5)]
            check(statuses[0] == 200 and 429 in statuses, "Auth quota cannot be bypassed by spoofing XFF")
            status, headers, body = request(base, "/api/auth/login", method="POST")
            check(status == 429 and headers.get("Retry-After") == "6", "429 and Retry-After")
            check(json.loads(body)["status"] == 429, "JSON error")
            security_headers(headers)
            print("PASS: restrictive auth quota, HTTP 429, Retry-After, error headers")

            time.sleep(0.7)
            check(request(base, "/api/catalog")[0] == 200, "Auth quota is separate from general API quota")
            statuses = [request(base, "/api/catalog")[0] for _ in range(12)]
            check(429 in statuses, "General API quota")
            for _ in range(8):
                check(request(base, "/api/auth/login", method="OPTIONS")[0] == 200, "OPTIONS exempt")
                check(request(base, "/")[0] == 200, "Docker health probe exempt")
            time.sleep(0.7)
            check(request(base, "/api/catalog")[0] == 200, "Quota recovers")
            check(docker("exec", name, "wget", "-qO-", "http://127.0.0.1:8080/").startswith("<!doctype html>"), "Image healthcheck")
            print("PASS: API quota, recovery, OPTIONS and image healthcheck")

            # Trust only the exact Docker bridge peer observed above, for this fixture.
            _, trusted_base = start_frontend("-trusted", real_ip + "/32")
            for ip in ("198.51.100.10", "198.51.100.11"):
                status, _, body = request(trusted_base, "/api/auth/login", {"X-Forwarded-For": ip, "X-Forwarded-Proto": "https"}, "POST")
                check(status == 200 and body.split("|")[:2] == [ip, ip], "Explicit trusted proxy and independent client quota")
                check(body.split("|")[3] == "https", "HTTPS scheme preserved from trusted proxy")
            check(request(trusted_base, "/api/auth/login", {"X-Forwarded-For": "198.51.100.10"}, "POST")[0] == 200, "Auth burst")
            check(request(trusted_base, "/api/auth/login", {"X-Forwarded-For": "198.51.100.10"}, "POST")[0] == 429, "Client quota")
            check(request(trusted_base, "/api/auth/login", {"X-Forwarded-For": "198.51.100.11"}, "POST")[0] == 200, "Other client unaffected")
            print("PASS: explicit trusted proxy, separate client identities and quotas")
        finally:
            for container in reversed(containers):
                docker("rm", "-f", container)
            if network_created:
                docker("network", "rm", network)


if __name__ == "__main__":
    main()
