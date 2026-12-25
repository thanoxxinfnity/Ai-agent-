# HTML Email

Use for newsletters, receipts, invitations and other designed mails. Mail programs are not browsers: many ignore modern CSS.

## Build
- Layout with nested tables (`role="presentation"`, cellpadding, cellspacing and border at 0), one column, 600 px wide at most, `width="100%"` inside.
- The styles that matter are written inline on each element. A style block in the head is only for extras such as phone sizes and dark mode;
  the mail must still work without it. No JavaScript, forms, video, position or web fonts that the text depends on.
- Fonts from the system with fallbacks. Body text 16 px with a line height of 1.5, buttons 44 px high or more.
- A button is a table cell with a background colour and a link inside, never a picture.
- Pictures by https address, with width and height, `display:block` and alt text. The mail must make sense with pictures switched off.
- Dark mode: no pure white logo on a clear background without an edge, and check that text does not depend on a background being kept.
- Keep the HTML under about 100 KB; some programs cut longer mails.

## Content
- Subject under 50 characters that says what is inside, and a hidden preview line that adds to it instead of repeating it.
- One purpose and one main button. The most important sentence comes first.
- A plain text version with the same content and full links.
- Mails to a list need a working way to unsubscribe and the sender's postal details. Ask for them; do not invent them.

## Check and send
Look at it at 360 px and 600 px, in light and dark, with pictures off. Test every link. Deliver the .html and .txt files. Sending is a
separate step: show the final text, the recipients and the sender, and send only after the user's clear yes.
