# Accessibility

Developers with disabilities should be able to learn vaxcer, run its examples, and contribute a change. This statement covers the Korean and English guides, the examples in this repository, and the contribution process.

## Priorities

Readers should be able to find a guide with a keyboard, navigate its sections with a screen reader, and follow an example at their preferred text size. Commands, error messages, and expected output should be available as text that readers can copy.

## Contributor expectations

- Give each section a descriptive heading. Use link text that names the destination.
- If a screenshot or diagram explains a step, describe that step in text. Include the command and its output when they matter.
- When you change navigation or an interactive control, try the affected task with a keyboard. In the pull request, describe what you tried, which browser or assistive technology you used, and what happened.

## Reporting accessibility issues

[Open a GitHub issue](https://github.com/vaxcer/vaxcer/issues/new). Tell us what you were trying to do, where you got stuck, and what would have helped. A page URL or file path helps us find the problem.

If relevant, include your browser, operating system, or assistive technology. A written description is enough. Screenshots and recordings are optional. You can report a barrier without sharing medical or disability information.

### Severity

Maintainers give priority to barriers that prevent someone from completing a task. Tell us whether you could reach the guide another way, for example when keyboard focus gets stuck in search.

### How we respond

Maintainers use the issue to ask follow-up questions, share available workarounds, and link fixes. After a fix, you are welcome to try the same task and tell us whether it works for you.

## Ownership and maintenance

The vaxcer maintainers look after this statement and accessibility reports. They review it when the documentation navigation or reporting process changes. When a new maintainer takes over, the handover includes open reports and any workarounds people rely on.

## Supported environments

On December 11, 2026, we checked keyboard navigation on the Korean and English getting-started pages in headless Chrome 158 on macOS. On both pages, the first Tab reached the “Skip to content” link. Enter moved focus past the navigation. The next Tab reached the first heading link in the guide. Screen reader support remains unverified.

## Known limitations

On the Korean getting-started page, some controls still have English names, including “Skip to content”, “Search”, and “Copy Code”. To bypass the navigation when the page opens, press Tab, then Enter. You can also read the getting-started guide as Markdown in the repository. [한국어 가이드](docs/guide/getting-started.md) · [English guide](docs/en/guide/getting-started.md)

## Feedback and improvements

To suggest clearer wording or a change to these practices, open an issue or propose an edit to this file. The [contributor guide](CONTRIBUTING.md) explains how to submit a pull request.
