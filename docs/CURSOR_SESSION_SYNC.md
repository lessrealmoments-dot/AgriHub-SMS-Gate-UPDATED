# Staying in sync across computers (Git + Cursor)

This repo includes a **Cursor agent transcript** so you can reopen context on another machine.

## What is in Git

| Path | Purpose |
|------|---------|
| `docs/cursor-agent-transcript.jsonl` | Export of the parent Cursor chat for this workspace (JSON Lines). Pull it on any PC after `git pull`. |
| This file | How to use the transcript and Git workflow. |

## End of every Cursor session (recommended)

1. Commit everything you care about (code + updated transcript):
   ```powershell
   cd "C:\Users\Sibugay Agrivet\Documents\AgriSMS Gateway 2.0"
   git status
   git add -A
   git commit -m "Session: describe what changed in plain English"
   git push agrihub master
   ```
2. **Refresh the transcript file** before commit if you want the file to match the latest chat:
   - Copy the newest `.jsonl` from your machine’s Cursor project folder, e.g.  
     `%USERPROFILE%\.cursor\projects\<project-folder>\agent-transcripts\<uuid>\<uuid>.jsonl`  
     over `docs/cursor-agent-transcript.jsonl`, then commit again.

The exact path depends on how Cursor named the project folder; search under `.cursor\projects` for `agent-transcripts` if needed.

## On a new computer

1. Clone the repo:
   ```powershell
   git clone https://github.com/lessrealmoments-dot/AgriHub-SMS-Gate-UPDATED.git
   cd AgriHub-SMS-Gate-UPDATED
   ```
2. Open the folder in **Android Studio** and/or **Cursor**.
3. In Cursor, open `docs/cursor-agent-transcript.jsonl` (or paste relevant parts into a new chat) so the assistant sees prior decisions and history.

## Remote name

This project uses a Git remote named **`agrihub`** pointing at:

https://github.com/lessrealmoments-dot/AgriHub-SMS-Gate-UPDATED.git

Your older remotes (`origin`, `github`) may still exist; use `git push agrihub master` for this canonical “session sync” remote.

## Security note

Transcripts can contain **paths, phone patterns, or snippets** from past messages. If the repo is ever **public**, review the transcript before pushing or keep the repo **private**.
