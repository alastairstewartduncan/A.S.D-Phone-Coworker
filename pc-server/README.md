# A.S.D Coworker PC server

A small MCP server for your home PC so the phone's agents can use your PC's files, your apps' databases, your Garmin
data and Ollama, privately over Tailscale.

## Set up (Windows)

1. Install Python 3.11+ and Tailscale on the PC (same Tailscale account as the phone).
2. `pip install "mcp[cli]" uvicorn garminconnect`
3. Set environment variables (PowerShell):
   ```powershell
   $env:ASD_BASE_DIR = "C:\Users\you\Documents\Coworker"   # folder the agent may use
   $env:ASD_DB_DIR   = "C:\Users\you\AppData\..."           # where your apps keep .db files (optional)
   $env:ASD_TOKEN    = "make-up-a-long-random-password"
   $env:GARMIN_EMAIL = "you@example.com"                     # optional
   $env:GARMIN_PASSWORD = "..."                              # optional
   ```
4. `python asd_pc_mcp.py`
5. On the phone: **Settings → MCP servers → Add server**
   - URL: `http://<your PC's Tailscale IP>:8000/mcp`
   - Auth: the `ASD_TOKEN` value
   - Tap **Test**: you should see the tools listed.

Tools: `list_files`, `read_file`, `search_files`, `write_file`, `list_databases`, `query_database` (read-only),
`garmin_activities`, `ask_ollama`.
