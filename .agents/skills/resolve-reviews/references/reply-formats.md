# GitHub Reply Formats

Use these templates when posting inline replies in Step 6.
Always quote `comment_id` to prevent shell injection.
Write each reply in the language of the review comment. Translate the templates as needed.

## VALID — fix succeeded

```
Applied in <abc1234>. (Source: <source>)
```

## VALID — fix failed

```
This is a valid point. It needs a manual fix, so it will be handled separately.
```

## INVALID

```
This suggestion differs from the project's conventions.
Source: <source> — "<quoted rule>"
The current code follows the rule, so no change was made.
```

## PARTIAL — accepted

```
This is partly valid. Applied in <abc1234>.
```

## PARTIAL — rejected

```
After review, we decided not to apply this change.
```

## PARTIAL — pending

```
This is under review. We will reply later.
```
