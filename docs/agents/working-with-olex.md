# Working with Olex

How Olex likes design rounds, reports and iterations to go. These are his rules, gathered from past threads.

## Design rounds
- Lead with the numbered questions, each with your recommended answer; background goes after. Ask only what still needs asking, no recap of earlier answers.
- Keep questions few (about three) and in plain words, no jargon. Pick simple, coherent defaults yourself (data migration, label wording) and apply them silently. When Olex seems tired, skip questions, use defaults and ask only for a go.
- During a design back-and-forth, wait for an explicit go before coding. "Can we...?" is a question: answer it, say your reading, and wait.
- "clarify before proceeding" means ask before coding; "just answer" or "answer" means short and direct.
- Build the narrow thing asked for, not a generalised system, unless Olex asks.
- Say the effort (small, medium or large) and whether ultracode is warranted.

## Phone and PC sides
- Shared phone and PC features (overlays, gyro displays) are iterated on one side only, the device Olex is testing on (the phone when he doesn't say), so only that part builds. Port to the other side and build it when he's done, or right away when he says "build for both" or "port right away".

## Looks
- Look-and-feel iterations (icons, mockups) are shown as previews in the project files until Olex approves; see `.claude/skills/design-preview/`.
- Guide pictures and mockups must match the real UI.
- The app never manages screen brightness, and hides the status and notification bars everywhere.

## Troubleshooting
- Investigate yourself. Report the root cause first and don't change the app until told: Olex wants to understand causes, not work around them.
- Don't call a cause "confirmed" from one short run.
- Before saying "all merged", check GitHub's branches and PRs: Olex also works outside this project.
