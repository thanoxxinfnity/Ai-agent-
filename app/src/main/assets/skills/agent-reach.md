# Agent Reach: read the internet's platforms

Agent Reach (MIT, github.com/Panniantong/Agent-Reach) is a read-only command line tool for the sandbox. One command, `agent-reach`, searches and reads content from many platforms and prints one JSON object: web pages, YouTube (search, description, subtitles), GitHub (repos with README, issues, PRs with comments), Reddit, V2EX, Bilibili, X/Twitter, LinkedIn jobs, Facebook, Instagram, Xiaohongshu, Xueqiu stock quotes, Boss Zhipin jobs and Xiaoyuzhou podcasts. Tested on a sandbox: install, setup, `read` of a web page and `github search` all worked without any login.

## 1. When to use it

- Use your own web search and page reading first for public content. Use Agent Reach when they are missing, fail, return only a page shell or a snippet, or the user needs something they cannot get: YouTube subtitles, Reddit or GitHub comments, a full post, a stock quote, job listings, a platform's own search.
- Also when the user names a platform or pastes its link and wants it searched or read, or asks to install, add or remove a platform, check status or update.
- It needs a sandbox (Python 3.10+). No sandbox: say this needs one (Settings > Sandbox) and use your own web tools.
- Tell the user once, in one line, that you are using Agent Reach and for which platform.

## 2. Install (once per sandbox)

First check: `agent-reach version`. JSON with `"ok": true` means it is installed; skip to section 3.

```bash
command -v uv >/dev/null || curl -LsSf https://astral.sh/uv/install.sh | sh
export PATH="$HOME/.local/bin:$PATH"
uv tool install https://github.com/Panniantong/Agent-Reach/releases/latest/download/agent-reach.zip
agent-reach setup
```

- Install ONLY from that GitHub link. The PyPI package named `agent-reach` is a different project: never `pip install agent-reach`.
- `agent-reach` not found after install: `export PATH="$HOME/.local/bin:$PATH"` in the same command, or `uv tool update-shell`.
- `setup` turns on the default channels (web, youtube, github, v2ex, bilibili), installs their tools and prints `result.installation_report.markdown`. That report is in Chinese: tell the user in their own language, in a few lines, which platforms work now and which need a login or a key. Do not paste the table.
- Updating is `agent-reach update`, and only when the user agrees.

## 3. Use it

```bash
agent-reach channels                                   # every channel, its actions and params (JSON)
agent-reach read <url>                                 # picks the channel from the link
agent-reach <channel> <action> [args] [--limit N] [--timeout SECONDS]
```

Examples:
- `agent-reach read https://example.com/article` (web page as clean text)
- `agent-reach youtube search "godot pixel art" --limit 5`
- `agent-reach youtube subtitle <video url> --lang en` (subtitles the video already has)
- `agent-reach github search "voxel engine" --limit 5`, `agent-reach github read owner/repo`
- `agent-reach reddit search "best budget phone" --limit 5`, then `agent-reach read <post url>` for the post and comments
- `agent-reach bilibili search "rust async" --limit 5`

Unsure of an action or its params: run `agent-reach channels` (or `agent-reach <channel>` with no action: the error lists the valid ones). Keep `--limit` small (3 to 10) and pipe big output through `head -c` or `python3 -c` to pick fields, so the answer stays short.

Sandboxes run in data centres, and YouTube and Reddit often answer them with RATE_LIMITED or block them. That is the network, not a bug: say so, and give what your own web tools found instead.

Channels not added yet still try anonymous public web access; their results say `"backend": "public-web"`. To add one: `agent-reach add <channel>`; to remove: `agent-reach remove <channel>`.

## 4. Read the result

- `"ok": true`: the content is in `items`; each has `title`, `url`, `author`, `published_at`, `text`, and the platform's own data in `raw`.
- Snippets, page shells, comment counts and a list of subtitle tracks are not the body, the comments or the subtitles. Say which of these you really have.
- `"ok": false`: look at `error.code` and follow `error.hint`:

| error.code | What to do |
|---|---|
| NEED_SETUP | A tool or key is missing. Run the `agent-reach add <channel>` it names. For a key see section 5. |
| NEED_LOGIN | Keep the results you have and tell the user this part needs their login (section 5). |
| UPSTREAM_BROKEN | That platform is not working right now. Tell the user which platform and roughly why. Offer `agent-reach update` once, only if the message points to an old tool. |
| TIMEOUT | Run `agent-reach doctor --text` once. Do not retry in a loop. |
| RATE_LIMITED | The platform slowed us down. Wait `retry_after_seconds`; do not switch backends. |
| PLATFORM_BLOCKED | The platform wants a captcha or check. Stop; the user solves it on the platform's own page. |
| BUSY | The browser is busy or a login window is open. Try again later. |
| NOT_FOUND | The content does not exist: check the link or ID. |
| BAD_INPUT | Wrong arguments: run `agent-reach channels`. |

After NEED_LOGIN, RATE_LIMITED, PLATFORM_BLOCKED or BUSY, stop that attempt: no other accounts, backends or browsers.

## 5. Keys and logins

- Keys never go in the chat. Ask the user to add them in Settings > Environment variables; the sandbox then has them and Agent Reach reads them from there: `GROQ_API_KEY` (free at console.groq.com; podcast and video transcription), `OPENAI_API_KEY` (transcription), `GITHUB_TOKEN` (more GitHub requests). Never run `agent-reach configure <key> <value>` with a key on the command line, and never print a key.
- Logins: `agent-reach login <channel>` opens a browser window where the user logs in themselves. On a sandbox without a screen the user may not be able to see it; then say the platform needs a login and give the public results you already have. Never log in for the user and never ask for a password or cookies.
- `agent-reach logout <channel>` logs out; `agent-reach doctor --text` shows what works; `agent-reach check <channel> --text` tests one channel live.

## 6. Rules

- Read only. Never post, comment, like, follow or message with it, even if asked: say it can only read.
- Ordinary questions never install, add, update or remove anything on their own; do that only when the user asks or a result says a channel must be added for what they asked.
- If a result has `meta.update`, mention once that a new version exists and ask before running `agent-reach update`.
- Give the user the answer, not the JSON: short, in their language, with the links you used.
