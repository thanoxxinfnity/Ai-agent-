# Pro website guide

For a site that should look made, not generated. Five open tools do the parts; this page says which one, when, and how to run it on the sandbox. Each has a library skill: load it with use_skill by its name when you get to that step. One or two are enough for most sites.

| Need | Skill | What it gives |
|---|---|---|
| A look that fits the business: colours, fonts, page structure | `ui-ux-pro-max` | a search over styles, palettes, font pairs and UX rules |
| "Like this site" with a link | `extract-design` | the site's colours, fonts, spacing and contrast as files |
| Text that moves in, living backgrounds, cards, galleries (React) | `react-bits` | ready components put into the user's project |
| A 3D world, product or film the visitor scrolls through | `3d-world-building` | a running Next.js and three.js site from 37 examples |
| Check, polish, make bolder or calmer | `impeccable` | a review and playbooks for layout, type, colour, motion |

## Order
1. Purpose first: who comes, what should they do, what does the user have already (logo, photos, texts, a brand). Ask only what you cannot find out. Never invent reviews, numbers, clients or prices.
2. Look: run the design search, or read the site they like. Choose one direction and say it in two sentences.
3. Build the page with the real words. A plain site is plain HTML and CSS; React only when the project has it or needs it; 3D only when it tells something.
4. Motion last, one clear job for each; skill `web-animation` has the libraries and tested code. With "reduce motion" on, everything must still be there.
5. Look at it yourself in the browser at 390 and 1280 px wide, scroll to the end, press the links, read the console. Then one polish round.

## Running the tools on the sandbox
Fetch a tool once, outside the user's project, at the commit in the link the skill text gives you (the 40 characters after the repository name):
```bash
get() { # owner/repo  commit  folder inside it
  d="$HOME/.aura-tools/${1##*/}"; [ -d "$d/$3" ] && { echo "$d/$3"; return; }
  mkdir -p "$d" && cd "$d" && git init -q && git remote add origin "https://github.com/$1" 2>/dev/null
  git sparse-checkout set --no-cone "/$3/" && git fetch -q --depth 1 --filter=blob:none origin "$2" && git checkout -q FETCH_HEAD && echo "$d/$3"
}
```
- Design search: `D=$(get nextlevelbuilder/ui-ux-pro-max-skill COMMIT .claude/skills/ui-ux-pro-max)`, then `python3 "$D/scripts/search.py" "tea shop warm" --design-system -p "Name"`. It needs only Python. Its colours are a suggestion: when they do not fit the subject, search again with other words or change them. The user's own brand colours always win.
- 3D site: `D=$(get haseeb090/3d-world-building COMMIT skills/3d-world-building)`, then `node "$D/scripts/new-site.cjs" my-site --world valley`, `cd my-site && npm install && npm run build`. Needs Node 20.9 or newer and about 700 MB of disk; look first with `node -v` and `df -h .`. `worlds/index.json` lists the examples.
- Design from a link: `npx -y designlang@13.4.1 URL --system-chrome --screenshots` (without a system Chrome leave out `--system-chrome`). The result is in `design-extract-output/`. Use it for proportions and feeling. Do not rebuild somebody else's site one to one, and never take their logo, texts or pictures, unless the site is the user's own.
- Components: in the user's React project, as the react-bits skill says. They may be used in the user's site; do not hand them on as a component pack.
- Review: read the playbook that fits under the impeccable link (`reference/polish.md`, `audit.md`, `layout.md`, `typeset.md`, `animate.md`). Its own program is optional; when it does not start, work from the texts.

No sandbox set: you can still use the skill texts and write one HTML file with everything inside. Say that the 3D and React parts need a sandbox.

## Done when
Phone and desktop looked at, no error in the console, text readable (contrast 4.5 to 1), buttons at least 44 px, pictures with sizes and alt text, one main action per page. Hand over the files or the link, and say what is still a placeholder.
