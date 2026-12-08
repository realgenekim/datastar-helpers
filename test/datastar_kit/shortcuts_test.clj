(ns datastar-kit.shortcuts-test
  (:require
   [clojure.java.io :as io]
   [clojure.java.shell :as sh]
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing]]
   [datastar-kit.ds :as ds]
   [datastar-kit.shortcuts :as shortcuts]
   [datastar-kit.testing :as kit-test]))

(defn- ex-type [f]
  (try
    (f)
    ::no-throw
    (catch clojure.lang.ExceptionInfo e
      (:type (ex-data e)))))

;; @spec SHORT-001, SHORT-002, SHORT-003, SHORT-004, SHORT-005, SHORT-006, SHORT-007, SHORT-008
(deftest validate-accepts-canonical-list-and-refuses-bad-inputs
  (testing "minimal {key, modifiers, when, action} and Spacebar are accepted"
    (let [items [{:key "j" :modifiers #{} :when :outside-input
                  :action {:post "/hopper/key" :body {:k "j"}}}
                 {:key " " :modifiers #{} :when {:matches ".hattach"}
                  :action {:click ".hattach input"}}
                 {:key "z" :modifiers #{:meta-or-ctrl} :when :global :does "Undo"
                  :action (ds/js "undo()") :repeat? false :prevent-default? false}]
          norm (shortcuts/validate! items)]
      (is (= 3 (count norm)))
      (is (= :outside-input (:when (first norm))))
      (is (= true (:repeat? (first norm))))
      (is (= false (:repeat? (nth norm 2))))))

  (testing "non-sequential or non-map entries fail loud"
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! {:key "j"}))))
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! ["j"])))))

  (testing "blank or non-string :key fails loud, except single Spacebar"
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "" :action (ds/js "x()")}]))))
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "   " :action (ds/js "x()")}]))))
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key :j :action (ds/js "x()")}])))))

  (testing "bad modifiers or conflicting :meta-or-ctrl fail loud"
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "j" :modifiers [:meta] :action (ds/js "x()")}]))))
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "j" :modifiers #{:super} :action (ds/js "x()")}]))))
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "z" :modifiers #{:meta-or-ctrl :meta} :action (ds/js "x()")}]))))
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "z" :modifiers #{:meta-or-ctrl :ctrl} :action (ds/js "x()")}])))))

  (testing "invalid :when fails loud"
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "j" :when :nowhere :action (ds/js "x()")}]))))
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "j" :when {:matches ""} :action (ds/js "x()")}]))))
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "j" :when {:matches "a" :closest "b"} :action (ds/js "x()")}])))))

  (testing "raw @post( and @get( actions are refused"
    (is (= :shortcuts/raw-datastar-action
           (ex-type #(shortcuts/validate! [{:key "j" :action "@post('/x')"}]))))
    (is (= :shortcuts/raw-datastar-action
           (ex-type #(shortcuts/validate! [{:key "j" :action (ds/js "@get('/x')")}]))))
    (is (= :shortcuts/invalid
           (ex-type #(shortcuts/validate! [{:key "j" :action {:post "" :body {}}}]))))
    (is (= :shortcuts/invalid
           (ex-type #(shortcuts/validate! [{:key "j" :action {:click ""}}])))))

  (testing "duplicate bindings fail loud, including case-insensitive collisions"
    (is (= :shortcuts/duplicate
           (ex-type #(shortcuts/validate!
                      [{:key "j" :action (ds/js "a()")}
                       {:key "j" :modifiers #{} :when :outside-input :action (ds/js "b()")}]))))
    (is (= :shortcuts/duplicate
           (ex-type #(shortcuts/validate!
                      [{:key "a" :case-insensitive? true :action (ds/js "a()")}
                       {:key "A" :modifiers #{:shift} :action (ds/js "b()")}]))))
    (testing "same key in different :when scopes is allowed"
      (is (= 2 (count (shortcuts/validate!
                       [{:key "Enter" :when {:matches ".hattach"} :action (ds/js "a()")}
                        {:key "Enter" :when {:matches ".other"} :action (ds/js "b()")}]))))))

  (testing ":does and boolean flags are validated"
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "j" :does "  " :action (ds/js "x()")}]))))
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "j" :repeat? "no" :action (ds/js "x()")}]))))
    (is (= :shortcuts/invalid (ex-type #(shortcuts/validate! [{:key "j" :prevent-default? 0 :action (ds/js "x()")}]))))))

;; @spec SHORT-010, SHORT-011, SHORT-012, SHORT-013, SHORT-014, SHORT-015, SHORT-016, SHORT-017, SHORT-018
(deftest compilation-attrs-fingerprint-and-inventory
  (let [keymap [{:key "j" :modifiers #{} :when :outside-input :does "Next card"
                 :action {:post "/hopper/key" :body {:k "j"}}}
                {:key "Enter" :modifiers #{:meta-or-ctrl} :when {:matches "textarea.hnote"}
                 :does "Send reply" :action (ds/js "submitNote(evt)") :prevent-default? false}
                {:key "x" :modifiers #{:alt} :when :global :does "Clear"
                 :action {:click "#clear-btn"}}
                {:key " " :modifiers #{} :when {:matches ".hattach"} :does "Attach photo"
                 :action {:click ".hattach input"}}]]
    (testing "empty list compiles to empty string with 0:<hash>"
      (is (= "" (shortcuts/keydown-expr [])))
      (is (re-matches #"^0:[0-9a-f]{8}$" (shortcuts/keymap-hash []))))

    (testing "early (:global / selector) clauses precede the input guard, :outside-input follows it"
      (let [expr (shortcuts/keydown-expr keymap)
            guard-idx (str/index-of expr "evt.target.closest('input,textarea,select,[contenteditable],[role=\"textbox\"]')")
            meta-idx (str/index-of expr "textarea.hnote")
            alt-idx (str/index-of expr "evt.code==='KeyX'")
            j-idx (str/index-of expr "evt.key==='j'")]
        (is (str/starts-with? expr "if(evt.defaultPrevented||evt.isComposing)return;"))
        (is (some? guard-idx))
        (is (< meta-idx guard-idx))
        (is (< alt-idx guard-idx))
        (is (< guard-idx j-idx))))

    (testing "attrs carries both window binding and deterministic fingerprint"
      (let [a1 (shortcuts/attrs keymap)
            a2 (shortcuts/attrs keymap)]
        (is (= a1 a2))
        (is (= (shortcuts/keydown-expr keymap) (:data-star-on:keydown__window a1)))
        (is (= (shortcuts/keymap-hash keymap) (:data-kit-shortcuts a1)))
        (is (re-matches #"^4:[0-9a-f]{8}$" (:data-kit-shortcuts a1)))))

    (testing "inventory returns normalized entries with readable :combo in order"
      (let [inv (shortcuts/inventory keymap)]
        (is (= ["j" "Cmd/Ctrl+Enter" "Alt+x" "Space"] (mapv :combo inv)))
        (is (= ["Next card" "Send reply" "Clear" "Attach photo"] (mapv :does inv)))
        (is (= [:outside-input {:matches "textarea.hnote"} :global {:matches ".hattach"}]
               (mapv :when inv)))))))

;; @spec SHORT-010, SHORT-011, SHORT-012, SHORT-013, SHORT-014, SHORT-015
(deftest compiled-expression-executes-correctly-in-real-v8
  (let [keymap [{:key "j" :modifiers #{} :when :outside-input :does "Next"
                 :action {:post "/nav" :body {:dir "down"}}}
                {:key "a" :modifiers #{} :when :outside-input :does "Option A"
                 :case-insensitive? true :repeat? false
                 :action (ds/js "hits.push('optA')")}
                {:key "?" :modifiers #{} :when :outside-input :does "Help"
                 :action {:click "#help-btn"}}
                {:key "Enter" :modifiers #{:meta-or-ctrl} :when {:matches "textarea.hnote"}
                 :does "Submit" :prevent-default? false
                 :action (ds/js "hits.push('submit')")}
                {:key "x" :modifiers #{:alt} :when :global :does "Clear"
                 :action (ds/js "hits.push('altX')")}]
        expr (shortcuts/keydown-expr keymap)
        script (str
                "const assert = require('node:assert/strict');\n"
                "const expr = " (pr-str expr) ";\n"
                "const run = new Function('evt', 'postJSON', 'document', 'hits', expr);\n"
                "function fire(overrides) {\n"
                "  const hits = [], posts = [], clicks = []; let prevented = 0;\n"
                "  const target = overrides.target || { matches: () => false, closest: () => null };\n"
                "  const evt = Object.assign({\n"
                "    key: '', code: '', ctrlKey: false, metaKey: false, altKey: false, shiftKey: false,\n"
                "    repeat: false, isComposing: false, defaultPrevented: false,\n"
                "    preventDefault() { prevented++; }, target\n"
                "  }, overrides);\n"
                "  const postJSON = (url, body) => { posts.push([url, body]); return Promise.resolve(); };\n"
                "  const document = { querySelector: sel => ({ click() { clicks.push(sel); } }) };\n"
                "  run(evt, postJSON, document, hits);\n"
                "  return { hits, posts, clicks, prevented };\n"
                "}\n"
                ;; 1. j outside input -> posts /nav {dir: 'down'} and prevents default
                "let r = fire({ key: 'j' });\n"
                "assert.deepEqual(r.posts, [['/nav', { dir: 'down' }]]);\n"
                "assert.equal(r.prevented, 1);\n"
                ;; 2. j inside textarea -> skipped by input guard
                "r = fire({ key: 'j', target: { matches: () => false, closest: () => ({}) } });\n"
                "assert.deepEqual(r.posts, []);\n"
                "assert.equal(r.prevented, 0);\n"
                ;; 3. Cmd+Enter inside textarea.hnote -> fires before input guard, prevent-default? false
                "r = fire({ key: 'Enter', metaKey: true, target: { matches: s => s === 'textarea.hnote', closest: () => ({}) } });\n"
                "assert.deepEqual(r.hits, ['submit']);\n"
                "assert.equal(r.prevented, 0);\n"
                ;; 4. Plain Enter inside textarea.hnote -> ignored
                "r = fire({ key: 'Enter', target: { matches: s => s === 'textarea.hnote', closest: () => ({}) } });\n"
                "assert.deepEqual(r.hits, []);\n"
                ;; 5. Alt+x on Mac where evt.key is dead char '≈' but evt.code is 'KeyX' -> fires even in textarea
                "r = fire({ key: '≈', code: 'KeyX', altKey: true, target: { matches: () => false, closest: () => ({}) } });\n"
                "assert.deepEqual(r.hits, ['altX']);\n"
                "assert.equal(r.prevented, 1);\n"
                ;; 6. Case-insensitive 'a' fires on both 'a' and Shift+'A', ignores repeat
                "assert.deepEqual(fire({ key: 'a' }).hits, ['optA']);\n"
                "assert.deepEqual(fire({ key: 'A', shiftKey: true }).hits, ['optA']);\n"
                "assert.deepEqual(fire({ key: 'a', repeat: true }).hits, []);\n"
                ;; 7. '?' works with shiftKey true (US keyboard) and clicks #help-btn
                "r = fire({ key: '?', shiftKey: true });\n"
                "assert.deepEqual(r.clicks, ['#help-btn']);\n"
                "assert.equal(r.prevented, 1);\n"
                ;; 8. defaultPrevented and isComposing skip everything
                "assert.deepEqual(fire({ key: 'j', defaultPrevented: true }).posts, []);\n"
                "assert.deepEqual(fire({ key: 'j', isComposing: true }).posts, []);\n"
                "console.log('V8-SHORTCUTS-OK');\n")
        res (sh/sh "node" "-e" script)]
    (is (= 0 (:exit res)) (str "node failed: " (:err res) (:out res)))
    (is (str/includes? (:out res) "V8-SHORTCUTS-OK"))))

;; @spec SHORT-020
(deftest raw-keydown-violations-flags-raw-handlers-and-respects-allow-list
  (let [tmp (.toFile (java.nio.file.Files/createTempDirectory "ds-shortcuts-scan" (make-array java.nio.file.attribute.FileAttribute 0)))]
    (try
      (spit (io/file tmp "app.js")
            "document.addEventListener('keydown', fn);\nconst ok = 1;\nel.onkeydown = handle;\n")
      (spit (io/file tmp "page.clj")
            "[:body (shortcuts/attrs keymap)]\n[:div {:data-star-on:keydown \"x()\"}]\n")
      (let [all (kit-test/raw-keydown-violations (.getPath tmp))]
        (is (= 3 (count all)))
        (is (= [[:add-event-listener "app.js" 1]
                [:onkeydown "app.js" 3]
                [:raw-datastar-keydown "page.clj" 2]]
               (mapv (juxt :kind :file :line) all))))
      (let [filtered (kit-test/raw-keydown-violations
                      (.getPath tmp)
                      {:allow-list [{:file "app.js" :pattern "onkeydown = handle" :reason "legacy control"}]})]
        (is (= 2 (count filtered)))
        (is (not (some #(= :onkeydown (:kind %)) filtered))))
      (finally
        (doseq [f (reverse (file-seq tmp))] (.delete f))))))
