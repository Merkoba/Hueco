# Notes for agents

## Releasing a new version

When you release a new version of Hueco, push it to GitHub automatically, without asking first, then notify the user that you just did.

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Run the tests and build the release APK (see the README).
3. Commit and push to `main`.
4. Check that the push arrived, then tell the user the version and what changed. If it failed, say so.

Never commit `hueco.jks`, `keystore.properties` or APK files. Every release must be signed with the same `hueco.jks`, or it won't install over the existing app.

Both files are in the `hueco` folder of the private repo `madprops/keys`. If they aren't in the project root, copy them from there. If you can't reach that repo, ask the user for access. Never create a new key.

## Comments

Comments are important, but only write one when it isn't clear what a function or piece of code is doing, or why.

- **Explain what the code can't show by itself**, such as a non-obvious reason, a workaround, a limit or a surprising side effect.
- **Don't comment code that is already clear.** Never repeat in words what a name or a line already says.
- Try a clearer name first. If the code is still not obvious, add the comment.
- Keep comments short, and update or remove them when the code changes.

## Vertical spacing (blank lines)

Follow a strict structural rule for blank lines rather than grouping statements by how related they are. It applies to statements in a block or lambda, class members and top-level declarations, in both `.kt` and `.kts` files.

- **Keep consecutive single-line statements together** with no blank lines between them, even when they are unrelated.
- **Separate anything that spans multiple lines** from its neighbours with one blank line, even when they are related. Don't add blank lines right after a block opens or right before it closes.
- This applies to **both** blocks (`if`/`else`, `for`, `while`, `try`/`catch`, `when`, functions, classes, multi-line lambdas) **and** single statements wrapped across lines (calls, assignments, call chains). If it takes more than one line, treat it as a block.
- **Treat a leading comment and the code it describes as one block.** Keep the comment attached to its code and put blank lines around the whole unit, even when the code is a single line. This includes KDoc.
  - When a comment describes several single-line statements, keep them grouped under it, then add a blank line before unrelated code.
- **Exception for lists of items:** don't add blank lines inside collection builders such as `listOf(...)`, argument and parameter lists, `when` branches or enum entries, even around comments or multi-line items.
- Keep one blank line after `package` and after the imports.

```kotlin
someAction()
val a = 5
val x = "something".length

if (a < 4) {
    doSomething()
}

val b = 49
otherAction()

// Leading comments belong to the block, so the blank line goes before the comment.
val result = compute(
    a,
    b,
    flag = true,
)

val c = result + 1

// A commented single line is also treated as a block.
val limit = 10

val d = c + limit

for (item in items) {
    val size = item.size

    when {
        size > 4 -> println("big")
        // No blank lines between branches.
        else -> println("small")
    }

    println(item)
}
```

Don't run an automatic formatter that wraps or joins lines, because that can break these rules.
