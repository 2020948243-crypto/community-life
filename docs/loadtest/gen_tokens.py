"""生成压测用的 200 个用户 token 到 tokens.csv（跳过系统代理直连 127.0.0.1）。"""
import json
import urllib.request
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8080"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def login(i):
    phone = "1380010%04d" % i
    body = json.dumps({"phone": phone, "password": "x"}).encode()
    req = urllib.request.Request(
        BASE + "/api/auth/login", data=body,
        headers={"Content-Type": "application/json"}, method="POST")
    with OPENER.open(req, timeout=10) as resp:
        data = json.loads(resp.read().decode())
    return data["data"]["token"]


def main():
    with ThreadPoolExecutor(max_workers=20) as pool:
        tokens = list(pool.map(login, range(1, 201)))
    with open("tokens.csv", "w", encoding="utf-8") as f:
        f.write("token\n")
        for t in tokens:
            f.write(t + "\n")
    print("tokens:", len(tokens), "ok")


if __name__ == "__main__":
    main()
