"""
INSTA HQ Real Backend Engine (Termux / Linux)
- Real AI LLM Chat (Gemini, OpenAI/OpenRouter/Groq, or Local Ollama)
- Real Obscura Rust Headless Browser Search for Researcher AI
- Real instagrapi Instagram Login, Reels Upload, and Comment Replies
- Real Skill Folder Storage & Prompt Injection
"""
import subprocess
from pathlib import Path
from typing import Dict, List, Optional

import requests
from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel

try:
    from instagrapi import Client as IGClient
    HAS_INSTAGRAPI = True
except Exception:
    IGClient = None
    HAS_INSTAGRAPI = False

BASE_DIR = Path(__file__).parent
SKILLS_DIR = BASE_DIR / "skills"
SESSIONS_DIR = BASE_DIR / "sessions"
SKILLS_DIR.mkdir(exist_ok=True)
SESSIONS_DIR.mkdir(exist_ok=True)

app = FastAPI(title="INSTA HQ Engine")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

IG_CLIENTS: Dict[str, object] = {}


def has_obscura_binary() -> bool:
    return subprocess.run(["which", "obscura"], capture_output=True).returncode == 0


def run_obscura_search(query: str) -> str:
    """Uses pre-installed Obscura Rust headless browser if available, else lightweight web fetch."""
    search_url = f"https://html.duckduckgo.com/html/?q={requests.utils.quote(query)}"
    if has_obscura_binary():
        try:
            proc = subprocess.run(
                ["obscura", "fetch", "--markdown", search_url],
                capture_output=True,
                text=True,
                timeout=20,
            )
            if proc.returncode == 0 and proc.stdout.strip():
                return proc.stdout.strip()[:4000]
        except Exception:
            pass
    try:
        r = requests.get(search_url, headers={"User-Agent": "Mozilla/5.0"}, timeout=15)
        text = " ".join(r.text.split())
        return text[:2500]
    except Exception as e:
        return f"Search unavailable: {e}"


def load_skills_context(skill_names: List[str]) -> str:
    blocks = []
    for name in skill_names:
        safe = "".join(c for c in name if c.isalnum() or c in ("-", "_", " ")).strip()
        folder = SKILLS_DIR / safe
        if folder.is_dir():
            for fp in sorted(folder.rglob("*")):
                if fp.is_file() and fp.suffix.lower() in {".md", ".txt", ".json", ".yaml", ".yml", ".py"}:
                    try:
                        txt = fp.read_text(encoding="utf-8", errors="ignore")[:3000]
                        blocks.append(f"### SKILL: {safe}/{fp.name}\n{txt}")
                    except Exception:
                        pass
    return "\n\n".join(blocks)


def call_llm(provider: str, api_key: str, model_or_url: str, system_prompt: str, user_msg: str) -> str:
    if provider == "gemini":
        if not api_key:
            raise HTTPException(status_code=400, detail="Gemini API key required in AI Engine settings.")
        model = model_or_url or "gemini-3.8-flash"
        url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={api_key}"
        payload = {
            "system_instruction": {"parts": [{"text": system_prompt}]},
            "contents": [{"role": "user", "parts": [{"text": user_msg}]}],
        }
        r = requests.post(url, json=payload, timeout=45)
        data = r.json()
        if r.status_code != 200:
            raise HTTPException(status_code=r.status_code, detail=str(data))
        return data["candidates"][0]["content"]["parts"][0]["text"]

    if provider == "ollama":
        base = (model_or_url or "http://127.0.0.1:11434").rstrip("/")
        r = requests.post(
            f"{base}/api/chat",
            json={
                "model": "llama3.2",
                "stream": False,
                "messages": [
                    {"role": "system", "content": system_prompt},
                    {"role": "user", "content": user_msg},
                ],
            },
            timeout=60,
        )
        return r.json().get("message", {}).get("content", "")

    base = (model_or_url or "https://api.openai.com/v1").rstrip("/")
    r = requests.post(
        f"{base}/chat/completions",
        headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
        json={
            "model": "gpt-4o-mini",
            "messages": [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": user_msg},
            ],
        },
        timeout=45,
    )
    data = r.json()
    if r.status_code != 200:
        raise HTTPException(status_code=r.status_code, detail=str(data))
    return data["choices"][0]["message"]["content"]


class ChatReq(BaseModel):
    agent_id: str
    agent_name: str
    system_prompt: str
    skills: List[str] = []
    message: str
    provider: str = "gemini"
    api_key: str = ""
    model_or_url: str = "gemini-3.8-flash"


class SkillUploadReq(BaseModel):
    name: str
    files: Dict[str, str]


class IGLoginReq(BaseModel):
    username: str
    password: str
    totp_code: Optional[str] = ""


class IGReplyReq(BaseModel):
    username: str
    media_id: str
    reply_text: str


@app.get("/api/health")
def health():
    return {
        "status": "ok",
        "obscura": has_obscura_binary(),
        "instagrapi": HAS_INSTAGRAPI,
        "logged_in_accounts": list(IG_CLIENTS.keys()),
    }


@app.post("/api/skills/upload")
def upload_skill(req: SkillUploadReq):
    safe = "".join(c for c in req.name if c.isalnum() or c in ("-", "_", " ")).strip() or "custom_skill"
    folder = SKILLS_DIR / safe
    folder.mkdir(parents=True, exist_ok=True)
    saved = []
    for fname, content in req.files.items():
        clean_name = Path(fname).name
        (folder / clean_name).write_text(content, encoding="utf-8")
        saved.append(clean_name)
    return {"ok": True, "skill": safe, "files": saved}


@app.post("/api/chat")
def chat(req: ChatReq):
    skills_txt = load_skills_context(req.skills)
    live_research = ""
    if req.agent_id == "ag-researcher" or any("obscura" in s.lower() for s in req.skills):
        live_research = "\n\n### LIVE OBSCURA WEB RESEARCH:\n" + run_obscura_search(req.message)

    full_system = req.system_prompt
    if skills_txt:
        full_system += "\n\n### ASSIGNED SKILLS:\n" + skills_txt
    if live_research:
        full_system += live_research

    reply = call_llm(req.provider, req.api_key, req.model_or_url, full_system, req.message)
    return {"ok": True, "reply": reply, "used_obscura": bool(live_research)}


@app.post("/api/ig/login")
def ig_login(req: IGLoginReq):
    if not HAS_INSTAGRAPI:
        raise HTTPException(status_code=500, detail="instagrapi not installed. Run bash termux_setup.sh")
    uname = req.username.lstrip("@").strip()
    cl = IGClient()
    sess_file = SESSIONS_DIR / f"{uname}.json"
    try:
        if sess_file.exists():
            cl.load_settings(sess_file)
        if req.totp_code:
            cl.login(uname, req.password, verification_code=req.totp_code)
        else:
            cl.login(uname, req.password)
        cl.dump_settings(sess_file)
        IG_CLIENTS[uname] = cl
        return {"ok": True, "username": f"@{uname}", "session_saved": True}
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"Instagram login failed: {e}")


@app.get("/api/ig/comments/{username}")
def ig_comments(username: str):
    uname = username.lstrip("@").strip()
    cl = IG_CLIENTS.get(uname)
    if not cl:
        raise HTTPException(status_code=401, detail="Account not logged in yet.")
    uid = cl.user_id_from_username(uname)
    medias = cl.user_medias(uid, amount=3)
    out = []
    for m in medias:
        cmts = cl.media_comments(m.id, amount=10)
        for c in cmts:
            out.append({"media_id": str(m.id), "user": f"@{c.user.username}", "text": c.text})
    return {"ok": True, "comments": out}


@app.post("/api/ig/reply")
def ig_reply(req: IGReplyReq):
    uname = req.username.lstrip("@").strip()
    cl = IG_CLIENTS.get(uname)
    if not cl:
        raise HTTPException(status_code=401, detail="Account not logged in yet.")
    cl.media_comment(req.media_id, req.reply_text)
    return {"ok": True, "replied": True}


if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host="127.0.0.1", port=8787)
