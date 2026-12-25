# Slide Deck

Use for presentations: a pitch, a report to show, a lesson, a school or college talk.

## Plan the talk first
1. Who listens, how long, and what they should do or know afterwards. Roughly one slide per minute.
2. Write the titles alone, each as a full statement ("Repeat orders doubled in March", not "Orders"). Read only the titles in order: they
   must tell the whole story. Fix the story here, not on finished slides.
3. For each title pick the one thing that proves it: a number, a chart, a picture, a short comparison. A slide with two proofs is two slides.

Every number needs a source from the user or from research you did now, named small at the bottom. Without a source it does not go in.

## Build
- Default: one HTML file with 1920 x 1080 slides scaled to the window, arrow keys and taps to move, the slide number shown, and a print
  style with one slide per page so it can be saved as PDF. Make a .pptx with python-pptx in the sandbox when the user must edit it in an
  office program, with real text boxes and charts, not pictures of slides.
- Text of 32 px or more at that size, titles 56 to 80. At most about 30 words on a slide; the rest belongs in speaker notes.
- One grid, one margin and two fonts for the whole deck. Three or four layouts repeated on purpose: title, statement, picture and text, data.
- Charts: name the lines directly instead of a legend, one strong colour for the point and grey for the rest, and an axis that starts at
  zero for bars.
- Avoid what makes decks look automatic: an icon beside every bullet, centred paragraphs, a new gradient per slide, a closing "Thank you"
  slide with nothing on it. End with the decision or next step you want.

## Check
Render every slide to a picture and look at each: nothing overflows or overlaps, the smallest text is readable on a phone, spelling is
right, and names and numbers match the source. Then send the file with send_file.
