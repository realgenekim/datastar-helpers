---
parent: high-level-design
prefix: SHORT
---

# Declarative Keyboard Shortcuts

## Context

Datastar apps typically accumulate keyboard handling across multiple places: a window `data-star-on:keydown__window` expression in Hiccup, plus several hand-written `document.addEventListener("keydown", ...)` listeners scattered across app JavaScript files.

That split creates three recurring failure modes:

1. **No single inventory.** Neither a help overlay nor an automated key-sweep test can list every shortcut the page handles without maintaining a second list that drifts from the handlers.
2. **Hidden ordering and guard bugs.** Document listeners run before window listeners; a raw listener that forgets `isComposing`, `defaultPrevented`, or the text-input guard steals keystrokes inside textareas or kills downstream keys silently.
3. **Unchecked contract skew.** Raw `@post(` expressions can sneak into keydown strings, duplicate bindings silently shadow each other, and a tab running stale JS after a hot reload gives no fingerprint of which keymap it actually loaded.

`datastar-kit.shortcuts` puts all page shortcuts in ONE Clojure data list and derives the binding, the fingerprint, and the inventory from that single value.

## Data shape

Each entry in a shortcut list is a map:

```clojure
[{:key "j" :modifiers #{} :when :outside-input :does "Next card"
  :action {:post "/hopper/key" :body {:k "j"}}}
 {:key "Enter" :modifiers #{:meta-or-ctrl} :when {:matches "textarea.hnote"}
  :does "Send reply"
  :action (ds/js "hopperSubmitKey(evt)") :prevent-default? false}]
```

| Field | Required | Values | Default |
|---|---|---|---|
| `:key` | Yes | Non-blank `evt.key` string (e.g. `"j"`, `"Enter"`, `" "`, `"?"`) | — |
| `:modifiers` | No | Set of `#{:meta :ctrl :meta-or-ctrl :alt :shift}` (`:meta-or-ctrl` exclusive of `:meta`/`:ctrl`) | `#{}` |
| `:when` | No | `:outside-input`, `:global`, `{:matches "<css>"}`, or `{:closest "<css>"}` | `:outside-input` |
| `:action` | Yes | `{:post url :body map}`, `{:click selector}`, `(ds/js "...")`, or non-blank kit-built JS string (never raw `@post(` / `@get(`) | — |
| `:does` | No | Non-blank human description for help and test reports | `nil` |
| `:repeat?` | No | Boolean; `false` guards with `!evt.repeat` | `true` |
| `:case-insensitive?` | No | Boolean; matches ASCII letters regardless of Shift/case | `false` |
| `:prevent-default?` | No | Boolean; `true` calls `evt.preventDefault()` before `:action` | `true` |

## Approach

**Validate loudly at render/startup.** `validate!` refuses malformed entries, unknown modifiers, invalid `:when` clauses, duplicate `[key modifiers when]` bindings, and raw `@post(` / `@get(` strings with structured `ex-info` (`:type :shortcuts/...`).

**One window binding, fixed ordering.** `keydown-expr` emits a single Datastar expression:

1. Leading guard: `if(evt.defaultPrevented||evt.isComposing)return;`
2. `:global` and selector-targeted (`{:matches ...}`, `{:closest ...}`) entries first — so shortcuts like `Cmd+Enter` inside a textarea fire before the input guard.
3. Input guard: skip if `evt.target` is inside `input,textarea,select,[contenteditable],[role="textbox"]`.
4. `:outside-input` entries last.

Every matching clause executes its action and returns immediately, so at most one shortcut fires per keystroke.

**Mac-safe Alt keys.** When `:alt` is in `:modifiers`, the generated clause matches `evt.code` (via the kit's Mac key-to-code table) instead of `evt.key`, avoiding macOS dead-character mangling.

**Fingerprint for skew detection.** `attrs` returns both `:data-star-on:keydown__window` and `:data-kit-shortcuts "<count>:<8-hex>"`, where the hex prefix is the SHA-256 of the compiled expression. A page test can assert the DOM carries the exact keymap compiled on the server.

**Same list feeds help and tests.** `inventory` returns normalized descriptors (including a human-readable `:combo` such as `"Cmd+Enter"` or `"j"`) from the exact same vector.

**Consumer ratchet.** `datastar-kit.testing/raw-keydown-violations` scans app JS and Clojure source trees for hand-written `keydown`/`keyup`/`keypress` listeners or raw `data-star-on:keydown` attributes outside an explicit allow-list.

## Decisions & alternatives

| Decision | Chosen | Alternatives | Rationale |
|---|---|---|---|
| Delivery mechanism | Compile to one `data-star-on:keydown__window` attribute in Clojure | New browser JS runtime file | Reuses Datastar's existing window binding; adds zero browser assets to embed or order. |
| `:action` surface | `{:post :body}`, `{:click selector}`, `(ds/js ...)` / kit string, refusing `@post(`/`@get(` | Arbitrary unvalidated JS strings | Makes raw `@post(` 204-retry bugs unrepresentable while still allowing explicit browser-side helpers. |
| `:when` scoping | `:outside-input`, `:global`, `{:matches css}`, `{:closest css}` | Only `:global` and `:nav` | Real apps have element-scoped shortcuts (e.g. `Cmd+Enter` in a composer textarea, `Enter`/`Space` on a custom attach label); selector guards bring those into the same single list instead of leaving raw `document.addEventListener` leaks behind. |
| Fingerprint attribute | `data-kit-shortcuts="<count>:<sha256-8>"` | None | Gives page tests and hot-reload diagnostics a mechanical check that browser and server agree on the keymap. |
| Default `preventDefault()` | `true`, opt-out via `:prevent-default? false` | Always `true` or always manual | Standard actions want `preventDefault()` automatically; conditional handlers (like undo when no toast is open) need to opt out so unhandled keys do not swallow browser defaults. |

## References

- `src/datastar_kit/shortcuts.clj` — `validate!`, `keydown-expr`, `keymap-hash`, `attrs`, `inventory`.
- `src/datastar_kit/testing.clj` — `raw-keydown-violations`.
- `src/datastar_kit/ds.clj` — `post-action*`, `js`, `JsExpr`, `mac-alt-codes`.
