# Design System

Use when a product needs one consistent look: "make our design system", screens that do not match each other, or before many new screens.

## Collect what is there
Search the code for colours, font sizes, spacing, corner radius, shadows and repeated components, and count how often each is used. Show
the result briefly: "14 greys, 5 used more than ten times". The often used values are the real system; the rest are accidents to merge.
With no product yet, start from the logo, brand colours or one screen the user likes.

## Decide the tokens
- Name by purpose, not by look: surface, surface-raised, text, text-muted, border, accent, on-accent, danger, success. Components use only
  these names. Raw values live in one file.
- Every colour name has a light and a dark value, checked as pairs: 4.5:1 for text on its surface, 3:1 for large text and control edges.
- Spacing on a 4 px base (4, 8, 12, 16, 24, 32, 48). Type in 5 to 7 sizes with line heights. Two or three radii. Motion: fast, normal, slow.

## Components
Start with the ones on most screens: button, text field, card, list row, dialog or sheet, menu, tab, message, empty state. For each one:
what it is for, its parts, its variants, and every state (normal, pressed, focused, disabled, loading, error). Show long text and a
right-to-left language where the product needs it. Do not add a variant nobody uses yet.

## Deliver
1. The tokens in the project's own form (Compose theme, CSS variables, Tailwind config), so the code really uses them.
2. One page that shows all tokens and components in light and dark, made from the same tokens.
3. A short DESIGN.md: principles in five lines, the token table, when to use which component, and what to avoid.
4. Moving old screens over is its own step: list them, change one, show it, and go on after the yes.
