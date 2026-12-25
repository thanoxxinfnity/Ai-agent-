# Clickable Prototype

Use when the user wants to try an idea in the hand before it is built: "make it clickable", "a demo for the client".

## Build
- One HTML artifact with CSS and JavaScript inside, no build step and nothing loaded from other sites, so it opens anywhere and offline.
- Keep one state object and one render function per screen. A tap changes the state, then the screen is drawn again. That stays easy to
  change, unlike handlers that each edit the page.
- Use a small set of believable sample data in one place at the top, marked as sample data. Nothing is sent anywhere: a "Pay" or "Send"
  button shows the next screen and says it is a demo.
- The whole main path works from start to end, including back, close, an empty list, a wrong input and a slow answer (a short wait with a
  loading state). Buttons outside the path say "Not part of this demo" instead of doing nothing.
- Fill the real phone screen when it opens on a phone; draw a frame around it only on a wide window.

## Feel
- 150 to 250 ms for most changes, moving only transform and opacity. Respect prefers-reduced-motion.
- Every control shows that it was pressed. The keyboard must not cover the field being typed in.

## Let the user adjust it
When a few values are open (accent, corner radius, density, text size), put them as CSS variables and add a small panel behind one
button, off by default. Show the chosen values as text so they can be passed on.

## Test before you show it
Open it in a real browser at 390 x 844 (browser tools or Playwright when there is a sandbox), tap through the whole path, look at a
screenshot of each screen, and read the console for errors. Say what you tested and what the demo only pretends to do.
