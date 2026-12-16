"""Regression checks for optional SSO in the Dokploy deployment."""
import json
import os
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parents[4]
folder = "deploy/docker-compose/dokploy/testing"

def render(overrides):
    env = {key: value for key, value in os.environ.items()
           if not key.startswith(("SSO_", "OPENFILZ_SECURITY_NO_AUTH", "NG_APP_AUTHENTICATION_ENABLED"))}
    env.update(overrides)
    return json.loads(subprocess.check_output(
        ["docker", "compose", "--env-file", f"{folder}/.env.example",
         "-f", f"{folder}/compose.yaml", "config", "--format", "json"],
        cwd=root, env=env))

def auth_flags(config, no_auth, enabled):
    services = config["services"]
    assert services["openfilz-api"]["environment"]["OPENFILZ_SECURITY_NO_AUTH"] == no_auth
    assert services["openfilz-web"]["environment"]["NG_APP_AUTHENTICATION_ENABLED"] == enabled
    assert "keycloak" not in services
    assert "keycloak-db" not in services

secure = render({})
auth_flags(secure, "false", "true")

anonymous = render({"OPENFILZ_SECURITY_NO_AUTH": "true",
                    "NG_APP_AUTHENTICATION_ENABLED": "false",
                    "SSO_ISSUER_URL": "", "SSO_CLIENT_ID": "", "SSO_API_AUDIENCE": "",
                    "SSO_JWK_SET_URI": ""})
auth_flags(anonymous, "true", "false")

issuer = "https://sso.example.com/realms/shared"
custom = render({"SSO_ISSUER_URL": issuer, "SSO_CLIENT_ID": "custom-web",
                 "SSO_API_AUDIENCE": "custom-api", "SSO_JWK_SET_URI": "https://keys.example.com/certs"})
auth_flags(custom, "false", "true")
api = custom["services"]["openfilz-api"]["environment"]
web = custom["services"]["openfilz-web"]["environment"]
assert api["OPENFILZ_JWT_ISSUER"] == web["NG_APP_AUTHENTICATION_AUTHORITY"] == issuer
assert api["SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_JWK_SET_URI"] == "https://keys.example.com/certs"
assert api["OPENFILZ_JWT_AUDIENCES"] == "custom-api"
assert web["NG_APP_AUTHENTICATION_CLIENT_ID"] == "custom-web"
print("PASS: secure defaults, no-auth with empty SSO settings, custom SSO settings")
