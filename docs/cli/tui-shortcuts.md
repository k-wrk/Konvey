# TUI Keyboard Shortcuts

Konvey's TUI is built for **universal ergonomics** — including compact and MacBook keyboards with **zero reliance on `F5`, `End`, `Home`, `PgUp`, or `PgDn`** (though those keys still work as silent aliases if your keyboard has them).

---

## Global Shortcuts

| Action | Primary Key | Also Accepted |
| :--- | :--- | :--- |
| **Next step** | `n` *(all steps)* · `Enter` *(steps 2–4)* | `Ctrl+N`, `F5` |
| **Previous step / Cancel** | `Esc` | — |
| **Navigate / Scroll 1 line** | `↑` / `↓` | `j` / `k` |
| **Fast scroll (±10 lines)** | `u` / `d` | `PgUp` / `PgDn` |
| **Follow logs / Jump to bottom** | `f` | `G`, `End` |
| **Jump to top** | `g` | `Home` |
| **Switch tab** *(Env editor / Review)* | `Tab` / `←` / `→` | `h` / `l`, `1`–`3` |
| **Quit** | `q` | `Ctrl+C` |

---

## Per-Screen Shortcuts

### Step 1 — Configuration (`ConfigScreen`)
| Key | Action |
| :--- | :--- |
| `↑` / `↓` (`j` / `k`) | Move between fields |
| `Enter` | Edit selected field (or toggle boolean) |
| `Space` | Toggle boolean field |
| `e` | Open the `env` / `secrets` modal editor (`a` add, `Enter` edit, `d` delete, `Tab` switch) |
| `s` *(or `Ctrl+S`)* | Save sanitized profile to JSON |
| `n` | Validate and start Preflight checks |

### Step 2 — Preflight (`PreflightScreen`)
| Key | Action |
| :--- | :--- |
| `↑` / `↓`, `u` / `d`, `f`, `g` | Scroll SSH preflight logs |
| `r` | Re-run all preflight checks |
| `Enter` or `n` | Proceed to Review |
| `Esc` | Back to Configuration |

### Step 3 — Review (`ReviewScreen`)
| Key | Action |
| :--- | :--- |
| `Tab`, `←` / `→`, `1`–`3` | Switch between `docker-compose.prod.yml`, masked `.env`, and Nginx snippet |
| `↑` / `↓`, `u` / `d`, `g` / `G` | Scroll preview |
| `Enter` or `n` | Start live deployment |
| `Esc` | Back to Preflight |

### Step 4 — Execution (`ExecutionScreen`)
| Key | Action |
| :--- | :--- |
| `↑` / `↓`, `u` / `d`, `g` | Scroll live deployment logs |
| `f` *(or `G`)* | Resume auto-follow at bottom of logs |
| `r` | Retry deployment (when failed) |
| `Enter` or `n` | Open Summary (when finished) |
| `Esc` | Back to Review (when not running) |

### Step 5 — Summary (`SummaryScreen`)
| Key | Action |
| :--- | :--- |
| `↑` / `↓`, `u` / `d`, `g` / `G` | Scroll Nginx + Cloudflare snippet |
| `Esc` | Return to Configuration |
| `q` | Exit Konvey |
