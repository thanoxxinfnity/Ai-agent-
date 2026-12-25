# Print Document

Use for things on paper or as PDF: a flyer, poster, menu, certificate, letter, invoice layout, one-page report, resume.

## Decide first
Paper size (A4 unless the user is in a Letter country), one or two sides, home printer or print shop, and the distance it is read from. A
flyer has three seconds: one headline, one picture or strong shape, what, when, where, and one thing to do. A report is read calmly: clear
headings, 60 to 75 characters per line.

## Build
- HTML with `@page { size: A4; margin: 0 }` and one box per page in millimetres. Make the PDF with Chromium in the sandbox:
  `page.pdf({ preferCSSPageSize: true, printBackground: true })`. Without a sandbox give the HTML and the way to print it as PDF.
- Text at 10 to 12 pt for documents. On a poster the smallest text follows the distance: about 1 cm of letter height for 3 m.
- Keep 10 mm free at the edges for home printers. A print shop usually wants 3 mm of bleed: let backgrounds run past the edge and keep text
  5 mm inside. Ask the shop for its own rules when it matters.
- Tables repeat their header on each page (`thead { display: table-header-group }`), rows and headings do not break badly
  (`break-inside: avoid`, `break-after: avoid`).
- Pictures at 300 dpi of their printed size: 10 cm needs about 1200 px. Say so when a picture is too small.
- A QR code is at least 2 cm wide, dark on light with a clear edge, with the address written below. Read it back to test it.

## Check
Turn every page of the PDF into a picture and look at it: page count, nothing cut off, fonts right (Hindi and other scripts need a font
that has them), dates, phone numbers and prices exactly as given. Certificates, letters and invoices only with details the user gave, never
in the name of an organisation they do not act for. Then send the PDF with send_file.
