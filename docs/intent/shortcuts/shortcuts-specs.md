# Declarative Keyboard Shortcuts — Specs

Design: `shortcuts-design.md`. "A shortcut list" is the sequential Clojure collection passed to `datastar-kit.shortcuts`. "The compiled expression" is the JS string returned by `keydown-expr`.

## Validation (`validate!`)

- [x] **SHORT-001**: `validate!` shall accept a sequential collection of shortcut maps and return normalized entries, or throw `ex-info` with `:type :shortcuts/invalid` when the input is not sequential or any entry is not a map.
- [x] **SHORT-002**: Every entry shall carry a non-blank string `:key` (or the single space `" "` for Spacebar), otherwise `validate!` shall throw `ex-info` with `:type :shortcuts/invalid` naming `:key`.
- [x] **SHORT-003**: `:modifiers` shall default to `#{}`; every modifier shall be in `#{:meta :ctrl :meta-or-ctrl :alt :shift}`, and `:meta-or-ctrl` shall not be combined with `:meta` or `:ctrl`, otherwise `validate!` shall throw `ex-info` with `:type :shortcuts/invalid`.
- [x] **SHORT-004**: `:when` shall default to `:outside-input`; accepted values shall be `:outside-input`, `:global`, `{:matches non-blank-str}`, or `{:closest non-blank-str}`, otherwise `validate!` shall throw `ex-info` with `:type :shortcuts/invalid`.
- [x] **SHORT-005**: `:action` shall be required and accept `{:post non-blank-url :body map}`, `{:click non-blank-selector}`, a `datastar-kit.ds.JsExpr`, or a non-blank string; any action string or `JsExpr` containing `@post(` or `@get(` shall be refused with `:type :shortcuts/raw-datastar-action`.
- [x] **SHORT-006**: Two entries that match the same normalized `[key modifiers when]` (with ASCII letters folded to lowercase when either entry sets `:case-insensitive? true`) shall be refused with `:type :shortcuts/duplicate`.
- [x] **SHORT-007**: When `:does` is present and non-nil, it shall be a non-blank string, otherwise `validate!` shall throw `ex-info` with `:type :shortcuts/invalid`.
- [x] **SHORT-008**: When `:repeat?`, `:case-insensitive?`, or `:prevent-default?` is present, it shall be a boolean, otherwise `validate!` shall throw `ex-info` with `:type :shortcuts/invalid`.

## Compilation and rendering (`keydown-expr`, `attrs`, `inventory`, `keymap-hash`)

- [x] **SHORT-010**: `keydown-expr` shall validate the list and return one JS expression starting with `if(evt.defaultPrevented||evt.isComposing)return;` (or an empty string when the list is empty).
- [x] **SHORT-011**: `keydown-expr` shall emit `:global` and selector-targeted (`{:matches ...}`, `{:closest ...}`) clauses before the input guard (`if(evt.target&&evt.target.closest&&evt.target.closest('input,textarea,select,[contenteditable],[role="textbox"]'))return;`), and `:outside-input` clauses after the input guard.
- [x] **SHORT-012**: Each clause shall enforce its exact modifiers: `:meta-or-ctrl` checks `(evt.metaKey||evt.ctrlKey)`, `:meta` checks `evt.metaKey&&!evt.ctrlKey`, `:ctrl` checks `evt.ctrlKey&&!evt.metaKey`, `:alt` checks `evt.altKey` and matches `evt.code` via the Mac-safe key-to-code map, `:shift` checks `evt.shiftKey`, absent modifiers are explicitly negated (`!evt.ctrlKey`, `!evt.metaKey`, `!evt.altKey`, and `!evt.shiftKey` except when `:case-insensitive?` is true or `:key` is a single non-alphanumeric symbol such as `?`).
- [x] **SHORT-013**: When `:repeat?` is `false`, the clause shall include `!evt.repeat`.
- [x] **SHORT-014**: Each matching clause shall call `evt.preventDefault();` before its action unless `:prevent-default?` is `false`, and shall end with `;return}` so at most one shortcut fires per keystroke.
- [x] **SHORT-015**: `{:post url :body map}` shall render via `datastar-kit.ds/post-action*`; `{:click selector}` shall look up `document.querySelector('<escaped>')` and call `.click()` when non-null; `JsExpr` and string actions shall emit their expression string; all keys and CSS selectors embedded in JS string literals shall be escaped.
- [x] **SHORT-016**: `attrs` shall return `{:data-star-on:keydown__window (keydown-expr shortcuts) :data-kit-shortcuts (keymap-hash shortcuts)}`.
- [x] **SHORT-017**: `inventory` shall validate the list and return an ordered vector of normalized maps `{:key :modifiers :when :does :combo :repeat? :case-insensitive?}` suitable for help displays and automated key sweeps.
- [x] **SHORT-018**: `keymap-hash` shall return `<count>:<8-lowercase-hex>` using the SHA-256 digest of the compiled `keydown-expr`.

## Consumer ratchet (`datastar-kit.testing/raw-keydown-violations`)

- [x] **SHORT-020**: `raw-keydown-violations` shall scan files under given roots for hand-written `addEventListener('keydown'|'keyup'|'keypress'`, `onkeydown`, or raw `data-star-on:keydown` literals not exempted by an allow-list entry `{:file :pattern :reason}`, returning a sorted vector of `{:file :line :kind :text}` maps.
