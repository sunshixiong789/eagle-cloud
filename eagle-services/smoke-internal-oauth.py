"""Exercise both internal HTTP clients against disposable smoke-test services."""
import base64
import hashlib
import http.cookiejar
import json
import os
import secrets
import sys
from urllib.error import HTTPError
from urllib.parse import parse_qs, urlencode, urlsplit
from urllib.request import HTTPCookieProcessor, HTTPRedirectHandler, Request, build_opener


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


http = build_opener(HTTPCookieProcessor(http.cookiejar.CookieJar()), NoRedirect())
auth = "http://127.0.0.1:" + sys.argv[1]
system = "http://127.0.0.1:" + sys.argv[2]


def request(method, url, status=200, *, bearer=None, form=None, payload=None, headers=None):
    headers = dict(headers or {})
    body = None
    if bearer:
        headers["Authorization"] = "Bearer " + bearer
    if form is not None:
        body = urlencode(form).encode()
        headers["Content-Type"] = "application/x-www-form-urlencoded"
    if payload is not None:
        body = json.dumps(payload).encode()
        headers["Content-Type"] = "application/json"
    try:
        response = http.open(Request(url, method=method, data=body, headers=headers), timeout=10)
    except HTTPError as exc:
        response = exc
    with response:
        if response.status != status:
            raise RuntimeError(f"{method} {urlsplit(url).path}: expected {status}, got {response.status}")
        if status == 302:
            return response.headers["Location"]
        if response.status == 200 and "json" in response.headers.get("Content-Type", ""):
            return json.load(response)


def service_token(client_id, scope):
    secret = os.environ["EAGLE_" + client_id.upper().replace("-", "_") + "_SECRET"]
    basic = base64.b64encode(f"{client_id}:{secret}".encode()).decode()
    result = request("POST", auth + "/oauth2/token", headers={"Authorization": "Basic " + basic},
                     form={"grant_type": "client_credentials", "scope": scope})
    return result["access_token"]


def user_token():
    verifier = secrets.token_urlsafe(48)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    redirect = "http://localhost:8080/auth/oauth2/callback"
    params = {"response_type": "code", "client_id": "eagleWeb", "redirect_uri": redirect,
              "scope": "openid profile", "code_challenge": challenge, "code_challenge_method": "S256"}
    request("POST", auth + "/login", 302, form={"username": "admin", "password": "EagleSmoke-2026-Only"})
    location = request("GET", auth + "/oauth2/authorize?" + urlencode(params), 302)
    code = parse_qs(urlsplit(location).query).get("code")
    if not code:
        raise RuntimeError("Admin login did not issue an authorization code")
    token = request("POST", auth + "/oauth2/token", form={"grant_type": "authorization_code",
                    "code": code[0], "code_verifier": verifier, "client_id": "eagleWeb", "redirect_uri": redirect})
    return token["access_token"]


to_auth = service_token("system-to-auth", "accounts.read")
to_system = service_token("auth-to-system", "authorization.read users.sync")
request("GET", auth + "/internal/accounts/count", 401)
request("GET", auth + "/internal/accounts/count", 401, bearer=to_system)
request("GET", auth + "/internal/online-users", 403, bearer=to_auth)
request("GET", auth + "/internal/accounts/count", bearer=to_auth)
account = request("GET", auth + "/internal/accounts/by-username/admin", bearer=to_auth)
batch = request("POST", auth + "/internal/accounts/batch", bearer=to_auth,
                payload={"accountIds": [account["accountId"]]})
if batch != [account]:
    raise RuntimeError("Batch lookup did not return the smoke administrator")

# Use a fresh account id only in the disposable system database.
account_id = secrets.randbelow(1 << 52) + 1
username = f"smoke-{account_id}"
request("POST", system + "/internal/users/from-account", 204, bearer=to_system,
        payload={"accountId": account_id, "username": username})
request("GET", system + f"/internal/authorization/{account_id}", bearer=to_system)
request("DELETE", system + f"/internal/users/from-account/{account_id}", 204, bearer=to_system)
request("GET", system + f"/internal/authorization/{account_id}", 404, bearer=to_system)

# A real user login resolves roles through auth -> system. Monitoring then uses system -> auth.
admin = user_token()
request("GET", auth + "/internal/accounts/count", 401, bearer=admin)
# Revoke a second test login; the monitor deliberately rejects revoking one's own session.
other_login = user_token()
encoded_claims = other_login.split(".")[1]
target_jti = json.loads(base64.urlsafe_b64decode(encoded_claims + "=" * (-len(encoded_claims) % 4)))["jti"]
online = request("GET", system + "/monitor/online-users", bearer=admin)
if not any(user["tokenId"] == target_jti for user in online["users"]):
    raise RuntimeError("Second admin session missing from the cross-service online-user query")
request("DELETE", system + "/monitor/online-users/" + target_jti, 204, bearer=admin)
remaining = request("GET", system + "/monitor/online-users", bearer=admin)
if any(user["tokenId"] == target_jti for user in remaining["users"]):
    raise RuntimeError("Revoked session still listed as online")
print("Verified OAuth machine grants, scoped internal APIs, admin login and cross-service session management")
