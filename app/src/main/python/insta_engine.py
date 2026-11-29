import json
import os
from pathlib import Path
from instagrapi import Client

CLIENTS = {}
SESS_DIR = Path(os.environ.get("HOME", ".")) / "ig_sessions"
SESS_DIR.mkdir(parents=True, exist_ok=True)


def login_account(username: str, password: str, totp_code: str = "") -> str:
    uname = username.lstrip("@").strip()
    if not uname or not password:
        return json.dumps({"ok": False, "error": "Username and password required"})
    cl = Client()
    sess_file = SESS_DIR / f"{uname}.json"
    try:
        if sess_file.exists():
            cl.load_settings(sess_file)
        if totp_code and totp_code.strip():
            cl.login(uname, password, verification_code=totp_code.strip())
        else:
            cl.login(uname, password)
        cl.dump_settings(sess_file)
        CLIENTS[uname] = cl
        return json.dumps({"ok": True, "username": f"@{uname}"})
    except Exception as e:
        return json.dumps({"ok": False, "error": str(e)})


def fetch_comments(username: str) -> str:
    uname = username.lstrip("@").strip()
    cl = CLIENTS.get(uname)
    if not cl:
        return json.dumps({"ok": False, "error": "Not logged in"})
    try:
        uid = cl.user_id_from_username(uname)
        medias = cl.user_medias(uid, amount=3)
        out = []
        for m in medias:
            for c in cl.media_comments(m.id, amount=10):
                out.append({"media_id": str(m.id), "user": f"@{c.user.username}", "text": c.text})
        return json.dumps({"ok": True, "comments": out})
    except Exception as e:
        return json.dumps({"ok": False, "error": str(e)})


def reply_comment(username: str, media_id: str, text: str) -> str:
    uname = username.lstrip("@").strip()
    cl = CLIENTS.get(uname)
    if not cl:
        return json.dumps({"ok": False, "error": "Not logged in"})
    try:
        cl.media_comment(media_id, text)
        return json.dumps({"ok": True})
    except Exception as e:
        return json.dumps({"ok": False, "error": str(e)})
