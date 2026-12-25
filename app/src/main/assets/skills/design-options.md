# Design Options

Use when the user wants to see choices before settling: "show me a few looks", "try another direction", a new screen, page, logo or
card with no design to follow yet. For the look of one chosen direction load the skill frontend-design-direction as well.

## 1. Find out what is fixed
- Look before you ask: the repository's colours, fonts and components, earlier screens, a screenshot the user sent. What exists is the
  starting point, and one option always stays close to it.
- Real content first. Use the user's own names, texts and numbers. If something is missing, write a clear label such as "Customer name"
  in its place; never make up quotes, customers, prices or statistics.
- Ask only what changes the result and cannot be found: who it is for, where it is seen (phone, desktop, print), what it must contain.
  One message with at most three questions, then work.

## 2. Make options that really differ
Three is a good number. Changing only a colour is not another option. Vary at least two of these between any two of them:
- structure: what is biggest, what comes first, one column or a grid, list or cards
- density: calm with much space, or compact for daily use
- type: which family leads, how far apart the sizes are
- colour: where the strong colour sits and how much of it there is
- interaction: a sheet, an inline change, a separate step

Write one line for each before you build it: "A, ledger: numbers lead, thin rules, no cards". If two lines sound alike, replace one.

## 3. Show them side by side
- One HTML artifact with all options below each other, each in a frame of the real size (390 x 844 for a phone screen), with its letter,
  name and one sentence on what it is good at. Letters stay the same later, so "B with the header of A" is clear.
- Every option is finished to the same level, in light and dark when the product has both.
- Text stays readable: 4.5:1 contrast for body text, touch targets of 44 px or more, nothing cut off at 360 px width.

## 4. Decide
Say which one you would take and why, in one sentence. Then change only what the user names. Keep the options they turned down out of the
next version, and record the choice with record_decision so it is not reopened in the next chat.
