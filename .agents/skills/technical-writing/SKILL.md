---
name: technical-writing
description: Write, review, or revise developer documentation. Use for READMEs, tutorials, troubleshooting guides, and API or configuration references, including edits to remove AI-sounding filler and translation artifacts from Korean or English prose.
---

# Technical writing

Follow the [Toss Technical Writing Guide](https://technical-writing.dev/) for both Korean and English documentation.

Use the requested document language, or match the surrounding pages. For a new page, identify the reader, what they already know, and the question that brought them here. For a copyedit, preserve the structure and examples unless the request calls for a broader change.

## Choose a form for the reader's question

| Reader's question | Writing decision |
|---|---|
| How do I get my first successful response? | In a tutorial, choose one working path. Give the prerequisites, carry one example through the steps, and put the expected response beside the request. Save optional configurations for later. |
| How do I change this setting in my app? | In a how-to, start from the reader's existing setup. Name the file, key, and change. Explain how to confirm it took effect. |
| Why did my change have no effect? | In troubleshooting, start with the symptom or exact diagnostic. Give a check that distinguishes likely causes. Pair each result with a remedy and a way to confirm recovery. |
| What does this option accept or return? | In a reference, use the exact identifier. Give the type, unit, default, and behavior on omission or failure where relevant. Use the same fields for comparable entries. |
| Why does one blocking call delay other requests? | In an explanation, follow one request through the components. Show what causes the wait and which other requests it affects. |

A README may serve several purposes. Give newcomers a first successful result and give returning readers links to specific tasks. [Toss on document types](https://technical-writing.dev/type/index.html) · [Diátaxis compass](https://diataxis.fr/compass/)

## Make the page easy to navigate

- Read the headings without the body. Can a reader find a task, symptom, or identifier in the sidebar? Use consistent names and heading levels across related pages. [Toss on predictable structure](https://technical-writing.dev/architecture/predictability.html)
- Open with the result or the condition that determines whether the page applies. Keep an overview if it helps readers choose a path. A simple lookup can start with the answer. [Toss on page overviews](https://technical-writing.dev/architecture/overview.html)
- Before a command, state its purpose and any prerequisite that changes how to run it. Keep required tool and dependency versions in the example. Explain placeholders and put expected output in a separate block. [Google on procedures](https://developers.google.com/style/procedures)
- If a section serves a different goal, consider a separate entry point. Link to it by task or identifier. Keep information needed for the current step beside that step. [Toss on linking related pages](https://technical-writing.dev/tutorial/structure.html)

## Edit AI-sounding prose without losing meaning

Ask what each sentence contributes. Remove an opening that repeats the title or a closing sentence that restates the result. Replace unsupported praise with an observed behavior when the source supplies one. Keep parallel wording when it helps readers compare table rows or recognize the same setting. Use the [humanizer examples](../humanizer/SKILL.md) for a deeper style pass. Judge each edit by the information it adds or preserves. Style alone cannot establish authorship.

Use an imperative for work the reader performs. Name the component for automatic behavior. “Retry the command” assigns work to the reader. “The client retries on the next call” identifies a trigger. Verify which is true. Keep qualifiers such as “by default” and “up to” when they set a limit on the claim. Distinguish requirements from recommendations. [Toss on sentence subjects](https://technical-writing.dev/sentence/subject.html) · [Google on prescriptive wording](https://developers.google.com/style/prescriptive-documentation)

In Korean, prefer a direct verb when a literal translation would read like “perform the configuration of the port.” Tell the reader to set the port. Omit the reader's pronoun when the instruction is clear. Follow the page's level of formality, define unfamiliar terms on first use, and keep the official spelling developers search for. [Toss on natural Korean](https://technical-writing.dev/sentence/natural-kor-expression.html) · [Toss on consistent terminology](https://technical-writing.dev/sentence/consistency.html)

## Verify the edit

Check identifiers, units, defaults, and exceptions against `main` or the working implementation that will merge into it. Describe vaxcer version boundaries in release notes. If a fact is missing, narrow the claim or flag the open question. Quote commands and diagnostics accurately. In this repository, write new code examples, comments, logs, and error messages in English.

Run changed runnable examples when feasible. Distinguish illustrative output from a result you observed. If headings move, check inbound links and published anchors. For a review, locate the passage and explain what a reader could misunderstand. For a file edit, apply the change and report what you verified.

For sample edits involving quickstart order, retry behavior, release differences, and timeout semantics, see the [worked edits](references/worked-edits.md).
