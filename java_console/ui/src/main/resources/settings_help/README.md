# Extra settings help for the rusEFI tuner

The INI tooltips (from the field comments in `firmware/integration/rusefi_config.txt`) stay the
short, one-line help that TunerStudio also shows. Files in this folder add longer help that only
the rusEFI tuner shows: explanations, examples, diagrams and wiki links.

When a setting or page has an entry here, the rusEFI tuner shows the entry instead of its INI help,
so write the whole help, not only what the INI text leaves out. The help card shows the summary
first; "More" shows the rest of the entry, including its diagrams.

## Format

Any `*.md` file in this folder. Files can be organized by topic; the file name has no meaning.

- `# <dialogName>`: help for a whole page or panel, opened by its "About this page" or
  "About this section" link. Use the INI `dialog = <dialogName>` name, for example
  `# idlePidSettings`; a table or curve uses its INI table or curve name.
- `## <fieldName>`: help for one setting. Use the INI field name, for example
  `## idleRpmPid_pFactor`, not the label shown in the tuner.
- Everything up to the next `#` or `##` heading belongs to that key.
- The first paragraph is the summary. The rest is shown when the help is expanded.
- `<!-- ... -->` comments are ignored.

Supported Markdown: paragraphs, `### sub-headings` (shown bold), `**bold**`, `*italic*`,
`` `code` ``, `-` bullet lists, links and images. Keep to this subset; anything else may show as
plain text.

## Images

Images are SVG files in `img/`, one file per diagram, on a line of their own and relative to the
help file: `![alt text](img/pid-terms.svg)`. Wide images are scaled down to the card width
(480 px). Always write alt text: it is shown if the image cannot be displayed.

Diagrams come from the wiki (`Images/figures/<name>-light.svg` and `<name>-dark.svg` in
rusefi_documentation). Do not copy them by hand: refer to `img/<name>.svg` in a help file, then run

    bin/sync_settings_help_figures.py

It writes `img/<name>.svg` for every figure the help files use: the light figure without its
embedded web font, with the dark figure's colours as an `@media (prefers-color-scheme: dark)` rule
that the tuner uses in dark mode. Run it again to pick up changed wiki figures. It reads
`../rusefi_documentation` when that checkout exists (or `--wiki DIR`), otherwise downloads from
GitHub.

## Keys

A key that the connected ECU's INI does not have is ignored, so help can be written for settings
that only some boards have. `ExtraHelpTest.bundledHelpKeysExistInTheIni` fails for a key that is
not in the reference INI (`rusefi_stm32f767_nucleo.ini`), which catches misspelled and renamed
settings.
