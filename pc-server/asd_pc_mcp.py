"""
A.S.D Coworker PC server: a small MCP server for your home PC, reached from the phone over Tailscale.

Gives the phone's agents access to:
  - a folder of files on the PC (list, read, search, write)
  - read-only SQL on SQLite databases your own apps keep (e.g. the family planner)
  - your Garmin activities (optional, via the garminconnect library)
  - Ollama models running on the PC

Run:  pip install "mcp[cli]" uvicorn garminconnect   (garminconnect is optional)
      set the settings below as environment variables, then:  python asd_pc_mcp.py
Then in the app: Settings → MCP servers → Add → URL http://<pc-tailscale-ip>:8000/mcp, Auth = your ASD_TOKEN.
"""
import json
import os
import sqlite3
import urllib.request
from datetime import date, timedelta
from pathlib import Path

from mcp.server.fastmcp import FastMCP

BASE_DIR = Path(os.environ.get("ASD_BASE_DIR", str(Path.home() / "Documents"))).resolve()
DB_DIR = Path(os.environ.get("ASD_DB_DIR", str(BASE_DIR))).resolve()
TOKEN = os.environ.get("ASD_TOKEN", "")
OLLAMA = os.environ.get("ASD_OLLAMA", "http://localhost:11434")
PORT = int(os.environ.get("ASD_PORT", "8000"))

mcp = FastMCP("asd-pc")


def _safe(path: str) -> Path:
    p = (BASE_DIR / path.lstrip("/\\")).resolve()
    if p != BASE_DIR and BASE_DIR not in p.parents:
        raise ValueError("Path is outside the shared folder")
    return p


@mcp.tool()
def list_files(subfolder: str = "") -> str:
    """List files in the shared PC folder (or a subfolder)."""
    root = _safe(subfolder)
    items = [str(p.relative_to(BASE_DIR)) + ("/" if p.is_dir() else "") for p in sorted(root.iterdir())][:300]
    return "\n".join(items) or "(empty)"


@mcp.tool()
def read_file(path: str, max_chars: int = 20000) -> str:
    """Read a text file from the shared PC folder."""
    return _safe(path).read_text(errors="replace")[:max_chars]


@mcp.tool()
def search_files(query: str, max_results: int = 30) -> str:
    """Search text files in the shared folder for lines containing the query."""
    hits, q = [], query.lower()
    for p in BASE_DIR.rglob("*"):
        if not p.is_file() or p.suffix.lower() not in {".txt", ".md", ".csv", ".json", ".al", ".kt", ".py", ".xml", ".log"}:
            continue
        try:
            for i, line in enumerate(p.read_text(errors="ignore").splitlines(), 1):
                if q in line.lower():
                    hits.append(f"{p.relative_to(BASE_DIR)}:{i}: {line.strip()[:200]}")
                    if len(hits) >= max_results:
                        return "\n".join(hits)
        except OSError:
            continue
    return "\n".join(hits) or "No matches."


@mcp.tool()
def write_file(path: str, content: str) -> str:
    """Create or overwrite a text file in the shared PC folder."""
    p = _safe(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content)
    return f"Saved {len(content)} characters to {p.relative_to(BASE_DIR)}"


@mcp.tool()
def list_databases() -> str:
    """List SQLite databases available for querying (e.g. your apps' data)."""
    dbs = [str(p.relative_to(DB_DIR)) for p in DB_DIR.rglob("*") if p.suffix.lower() in {".db", ".sqlite", ".sqlite3"}]
    return "\n".join(dbs[:100]) or "No databases found."


@mcp.tool()
def query_database(database: str, sql: str) -> str:
    """Run a read-only SELECT on one of the SQLite databases. Use list_databases first; ask for table names with
    SELECT name FROM sqlite_master WHERE type='table'."""
    if not sql.strip().lower().startswith(("select", "with", "pragma table_info")):
        return "Only read-only SELECT queries are allowed."
    db = (DB_DIR / database).resolve()
    if DB_DIR not in db.parents:
        return "Database is outside the allowed folder."
    con = sqlite3.connect(f"file:{db}?mode=ro", uri=True)
    try:
        cur = con.execute(sql)
        cols = [d[0] for d in cur.description or []]
        rows = cur.fetchmany(200)
        return json.dumps({"columns": cols, "rows": rows}, default=str)[:30000]
    finally:
        con.close()


@mcp.tool()
def garmin_activities(days: int = 14) -> str:
    """Recent Garmin activities (needs GARMIN_EMAIL and GARMIN_PASSWORD set on the PC and the garminconnect package)."""
    try:
        from garminconnect import Garmin
    except ImportError:
        return "Install the garminconnect package on the PC to use this."
    email, password = os.environ.get("GARMIN_EMAIL"), os.environ.get("GARMIN_PASSWORD")
    if not email or not password:
        return "Set GARMIN_EMAIL and GARMIN_PASSWORD on the PC."
    g = Garmin(email, password)
    g.login()
    start = (date.today() - timedelta(days=days)).isoformat()
    acts = g.get_activities_by_date(start, date.today().isoformat())
    out = []
    for a in acts[:100]:
        out.append({
            "date": a.get("startTimeLocal"), "type": (a.get("activityType") or {}).get("typeKey"),
            "name": a.get("activityName"), "km": round((a.get("distance") or 0) / 1000, 2),
            "minutes": round((a.get("duration") or 0) / 60, 1), "avg_hr": a.get("averageHR"),
            "training_effect": a.get("aerobicTrainingEffect"),
        })
    return json.dumps(out)


@mcp.tool()
def ask_ollama(prompt: str, model: str = "llama3.2") -> str:
    """Ask a model running in Ollama on the PC (private and free)."""
    req = urllib.request.Request(
        f"{OLLAMA}/api/generate",
        data=json.dumps({"model": model, "prompt": prompt, "stream": False}).encode(),
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=300) as r:
        return json.loads(r.read()).get("response", "")


def main() -> None:
    import uvicorn
    from starlette.middleware.base import BaseHTTPMiddleware
    from starlette.responses import JSONResponse

    app = mcp.streamable_http_app()

    class TokenCheck(BaseHTTPMiddleware):
        async def dispatch(self, request, call_next):
            if TOKEN and request.headers.get("authorization", "") != f"Bearer {TOKEN}":
                return JSONResponse({"error": "unauthorised"}, status_code=401)
            return await call_next(request)

    app.add_middleware(TokenCheck)
    print(f"A.S.D PC server on port {PORT}, sharing {BASE_DIR}")
    uvicorn.run(app, host="0.0.0.0", port=PORT)


if __name__ == "__main__":
    main()
