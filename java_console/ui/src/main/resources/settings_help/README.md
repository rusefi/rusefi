# Settings help in the rusEFI tuner

Each setting in the tuner has a short tooltip that comes from the INI file. The files in this
folder add longer help: explanations, examples, diagrams and wiki links. Only the rusEFI tuner shows
it; TunerStudio keeps showing the short tooltip.

## The whole process

1. **You write the wiki page and its diagrams**, as you do today. Diagrams go in the wiki repository
   as `Images/figures/<name>-light.svg` and `<name>-dark.svg`.
2. **You write a help file** (format below), for example `idle-closed-loop.md`, and send it to the
   developer, or add it with a pull request to the rusefi repository
   (github.com/rusefi/rusefi), in the folder `java_console/ui/src/main/resources/settings_help/`,
   next to this README.
3. **The developer copies the diagrams** by running `bin/sync_settings_help_figures.py`. It finds
   every diagram the help files use and saves each light/dark pair as one file in `img/`.
4. **The help ships with the tuner.** This folder is built into the tuner, so new help reaches users
   with the next tuner release.
5. **The tuner matches the help to settings.** Each section of a help file is headed by the name of a
   setting or page. The tuner shows the section on that setting or page.
6. **The user sees it in the help card.** Hovering over a setting opens a small card with the
   section's first paragraph. "More" opens everything else in the section, including the diagrams.
   A page or panel with help gets an "About this page" or "About this section" link that opens the
   same kind of card.

## The help file

Two files in this folder help you start:

- [`TEMPLATE.md`](TEMPLATE.md): a blank help file to copy. Give the copy a name for its topic, for
  example `boost-control.md`, and replace the text in angle brackets. The tuner ignores the template
  itself.
- [`idle-closed-loop.md`](idle-closed-loop.md): a finished example, the help for the Closed Loop
  Idle panel, written from the wiki page
  [Open and closed loop](https://wiki.rusefi.com/Open-And-Closed-Loop/).

In short, a help file looks like this:

```markdown
# idlePidSettings

Closed loop idle corrects the idle valve so the RPM stays on target.

Longer explanation, examples, typical values...

![The open-loop table gives a base position and the PID adds a correction.](img/closed-loop.svg)

[Open and closed loop explained](https://wiki.rusefi.com/Open-And-Closed-Loop/)

## idleRpmPid_pFactor

Proportional gain: reacts to how far the RPM is from the target right now.

- Too high: the idle hunts.
- Too low: slow recovery after a load is added.
```

- `# name` is a page or panel, `## name` is one setting. The name is the setting's internal INI
  name, for example `idleRpmPid_pFactor`, not the label "P-factor" shown in the tuner. See
  [Finding setting names](#finding-setting-names) below.
- The **first paragraph** is the summary in the small card. Keep it to one or two sentences.
- Write the **whole help**: in the tuner it replaces the short tooltip.
- Use plain paragraphs, `**bold**`, `*italic*`, `` `code` ``, `-` bullet lists, links and
  `### sub-headings`. No tables, no HTML.
- A diagram is `![one sentence describing it](img/<wiki name>.svg)` on its own line.

## Finding setting names

There are more than a thousand settings, so two commands find the names for you. Run them in the
rusefi repository; if you cannot, ask the developer to run them and send you the result.

- **Start a help file for a page or panel:**

      ./gradlew :ui:settingsHelpStarter --args="Closed Loop Idle"

  Use the page or panel title as the tuner shows it. This writes `closed-loop-idle.md` in this
  folder with one empty section per panel and setting, already headed by the right name, with the
  label and current INI tooltip in a comment. Write the help under each heading. Sections you leave
  empty are ignored, so the tuner keeps the INI tooltip for them.

- **List every setting:**

      ./gradlew :ui:settingsHelpList

  This writes `java_console/ui/build/settings-help/settings-list.md`: a table of every page, panel
  and setting with its menu, label and INI name, and whether it already has help. Search it for the
  label you see in the tuner.

## Diagrams

Make them as for the wiki. To display well in the tuner:

- The card shows diagrams **480 px wide**: use at least 16 px text in a 720 px figure.
- Keep colours as CSS variables (`--ink`, `--accent` ...) like the current figures.
- No scripts, embedded pictures or animations.
