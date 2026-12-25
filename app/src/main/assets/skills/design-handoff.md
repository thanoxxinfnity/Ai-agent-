# Design Handoff

Use when a design is agreed and somebody else builds it: a developer, another AI tool, or a later chat. The package must be enough for
someone who never saw this conversation.

## Folder
```
handoff/
  README.md       the document below
  design/         the HTML prototype or screens, as reference
  screens/        one picture per screen and state, numbered in the order of use
  assets/         logos, icons and pictures that ship, with their licence or origin
  tokens.json     colours, type, spacing, radius, motion
```

## README, in this order
1. What it is: the goal, who uses it, and which part this package covers and which it does not.
2. How exact it is: final look to be matched, or a sketch whose layout counts and whose look is open. The HTML files show the design; they
   are rebuilt in the project's own framework and components, not copied into it.
3. Screens: for each its purpose, layout from top to bottom with sizes and spacing, the exact texts, and which component to use.
4. Behaviour: what each control does, animations with duration and easing, scrolling, keyboard, and back.
5. States: empty, loading, error, offline, no permission, longest text, and light and dark.
6. Data: what each screen needs, where it comes from, and the rules for input.
7. Accessibility: labels for controls without text, focus order, contrast, and touch size.
8. Decisions already made with the reason, and questions still open with a suggestion. Do not hide a guess among the facts.
9. How to tell it is done: a list of checks that can be ticked off.

## Before sending
Read the numbers from the real files, not from memory. Open each picture. Follow the README as if you knew nothing: whatever you had to
look up elsewhere is missing. Leave out keys, private addresses and personal data. Send the zip with send_file, or put it in the
repository when the user asked for that.
