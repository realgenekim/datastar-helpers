(ns datastar-kit.shortcuts
  "Declarative keyboard shortcuts for Datastar pages.

   One data list of {:key :modifiers :when :action} maps drives:
   - validate!    — fails loud on malformed entries, duplicates, or raw @post/@get
   - keydown-expr — compiles the single window-keydown Datastar JS expression
   - keymap-hash  — deterministic <count>:<8-hex> SHA-256 fingerprint
   - attrs        — Hiccup attribute map {:data-star-on:keydown__window ...
                                          :data-kit-shortcuts ...}
   - inventory    — normalized data rows for help overlays and automated tests

   Design and specs: docs/intent/shortcuts/."
  (:require
   [clojure.string :as str]
   [datastar-kit.assets :as assets]
   [datastar-kit.ds :as ds])
  (:import
   (datastar_kit.ds JsExpr)
   (java.nio.charset StandardCharsets)))

(def ^:private allowed-modifiers
  #{:meta :ctrl :meta-or-ctrl :alt :shift})

(def ^:private input-guard-selector
  "input,textarea,select,[contenteditable],[role=\"textbox\"]")

(def ^:private mac-alt-codes
  {"x" "KeyX" "z" "KeyZ" "d" "KeyD" "s" "KeyS" "c" "KeyC" "v" "KeyV"
   "a" "KeyA" "e" "KeyE" "f" "KeyF" "k" "KeyK" "n" "KeyN" "p" "KeyP"
   "r" "KeyR" "t" "KeyT" "w" "KeyW" "q" "KeyQ" "o" "KeyO" "i" "KeyI"
   "l" "KeyL" "g" "KeyG" "h" "KeyH" "j" "KeyJ" "m" "KeyM" "b" "KeyB"
   "1" "Digit1" "2" "Digit2" "3" "Digit3" "4" "Digit4" "5" "Digit5"
   "6" "Digit6" "7" "Digit7" "8" "Digit8" "9" "Digit9" "0" "Digit0"})

(def ^:private raw-datastar-re
  #"(?:^|[^A-Za-z0-9_])@(?:post|get)\s*\(")

(defn- invalid! [msg data]
  (throw (ex-info msg (assoc data :type (or (:type data) :shortcuts/invalid)))))

(defn- js-escape
  "Escape a string for safe inclusion inside a single-quoted JS literal."
  [s]
  (-> s
      (str/replace "\\" "\\\\")
      (str/replace "'" "\\'")
      (str/replace "\n" "\\n")
      (str/replace "\r" "\\r")
      (str/replace "\u2028" "\\u2028")
      (str/replace "\u2029" "\\u2029")))

(defn- valid-key? [k]
  (and (string? k)
       (or (= k " ")
           (not (str/blank? k)))))

(defn- valid-when? [w]
  (or (= w :outside-input)
      (= w :global)
      (and (map? w)
           (= 1 (count w))
           (contains? #{:matches :closest} (first (keys w)))
           (string? (first (vals w)))
           (not (str/blank? (first (vals w)))))))

(defn- ascii-letter? [s]
  (boolean (and (string? s) (= 1 (count s)) (re-matches #"[A-Za-z]" s))))

(defn- non-alnum-symbol? [s]
  (boolean (and (string? s) (= 1 (count s)) (re-matches #"[^A-Za-z0-9\s]" s))))

(defn- compile-action [idx action]
  (cond
    (instance? JsExpr action)
    (let [expr (:expr action)]
      (when-not (and (string? expr) (not (str/blank? expr)))
        (invalid! (str "shortcut #" idx ": JsExpr :action must be non-blank") {:index idx :field :action}))
      (when (re-find raw-datastar-re expr)
        (invalid! (str "shortcut #" idx ": raw @post/@get is refused; use {:post url :body map} or ds/post-action*")
                  {:type :shortcuts/raw-datastar-action :index idx :action expr}))
      expr)

    (string? action)
    (do
      (when (str/blank? action)
        (invalid! (str "shortcut #" idx ": string :action must be non-blank") {:index idx :field :action}))
      (when (re-find raw-datastar-re action)
        (invalid! (str "shortcut #" idx ": raw @post/@get is refused; use {:post url :body map} or ds/post-action*")
                  {:type :shortcuts/raw-datastar-action :index idx :action action}))
      action)

    (and (map? action) (contains? action :post))
    (let [{:keys [post body]} action]
      (when-not (and (string? post) (not (str/blank? post)))
        (invalid! (str "shortcut #" idx ": {:post ...} requires a non-blank URL string")
                  {:index idx :field :action}))
      (when (and (some? body) (not (map? body)))
        (invalid! (str "shortcut #" idx ": {:post ... :body ...} requires a map :body")
                  {:index idx :field :action}))
      (ds/post-action* post (or body {})))

    (and (map? action) (contains? action :click))
    (let [sel (:click action)]
      (when-not (and (string? sel) (not (str/blank? sel)))
        (invalid! (str "shortcut #" idx ": {:click ...} requires a non-blank CSS selector")
                  {:index idx :field :action}))
      (str "const _el=document.querySelector('" (js-escape sel) "');if(_el)_el.click()"))

    :else
    (invalid! (str "shortcut #" idx ": :action must be {:post url :body map}, {:click selector}, (ds/js ...), or a non-blank kit expression string")
              {:index idx :field :action :action action})))

(defn- normalize-entry [idx entry]
  (when-not (map? entry)
    (invalid! (str "shortcut #" idx " must be a map") {:index idx :entry entry}))
  (let [k (:key entry)
        mods (if (nil? (:modifiers entry)) #{} (:modifiers entry))
        w (if (nil? (:when entry)) :outside-input (:when entry))
        does (:does entry)
        repeat? (if (contains? entry :repeat?) (:repeat? entry) true)
        ci? (if (contains? entry :case-insensitive?) (:case-insensitive? entry) false)
        pd? (if (contains? entry :prevent-default?) (:prevent-default? entry) true)]
    (when-not (valid-key? k)
      (invalid! (str "shortcut #" idx ": :key must be a non-blank string (or \" \" for Space)")
                {:index idx :field :key :key k}))
    (when-not (set? mods)
      (invalid! (str "shortcut #" idx ": :modifiers must be a set of modifier keywords")
                {:index idx :field :modifiers :modifiers mods}))
    (let [bad-mods (remove allowed-modifiers mods)]
      (when (seq bad-mods)
        (invalid! (str "shortcut #" idx ": unknown modifier(s) " (pr-str (vec bad-mods)))
                  {:index idx :field :modifiers :unknown (vec bad-mods)})))
    (when (and (contains? mods :meta-or-ctrl)
               (or (contains? mods :meta) (contains? mods :ctrl)))
      (invalid! (str "shortcut #" idx ": :meta-or-ctrl cannot be combined with :meta or :ctrl")
                {:index idx :field :modifiers :modifiers mods}))
    (when-not (valid-when? w)
      (invalid! (str "shortcut #" idx ": :when must be :outside-input, :global, {:matches css}, or {:closest css}")
                {:index idx :field :when :when w}))
    (when (and (some? does) (or (not (string? does)) (str/blank? does)))
      (invalid! (str "shortcut #" idx ": :does must be a non-blank string when present")
                {:index idx :field :does :does does}))
    (doseq [[field v] [[:repeat? repeat?] [:case-insensitive? ci?] [:prevent-default? pd?]]]
      (when-not (boolean? v)
        (invalid! (str "shortcut #" idx ": " field " must be a boolean")
                  {:index idx :field field :value v})))
    {:key k
     :modifiers mods
     :when w
     :does does
     :repeat? repeat?
     :case-insensitive? ci?
     :prevent-default? pd?
     :action (:action entry)
     :action-js (compile-action idx (:action entry))}))

(defn- conflict-keys [{:keys [key modifiers when case-insensitive?]}]
  (if (and case-insensitive? (ascii-letter? key))
    [[(str/lower-case key) (disj modifiers :shift) when]
     [(str/upper-case key) (conj modifiers :shift) when]]
    [[key modifiers when]]))

;; @spec SHORT-001, SHORT-002, SHORT-003, SHORT-004, SHORT-005, SHORT-006, SHORT-007, SHORT-008
(defn validate!
  "Validate a sequential collection of declarative shortcut maps and return
   the normalized entries. Throws ex-info with :type :shortcuts/invalid,
   :shortcuts/raw-datastar-action, or :shortcuts/duplicate on failure."
  [shortcuts]
  (when-not (sequential? shortcuts)
    (invalid! "shortcuts must be a sequential collection" {:value shortcuts}))
  (let [entries (vec (map-indexed normalize-entry shortcuts))]
    (reduce (fn [seen entry]
              (let [cks (conflict-keys entry)]
                (doseq [ck cks]
                  (when (contains? seen ck)
                    (invalid! (str "duplicate shortcut binding for " (pr-str ck))
                              {:type :shortcuts/duplicate :binding ck :entry (dissoc entry :action-js)})))
                (into seen cks)))
            #{}
            entries)
    entries))

(defn- modifier-checks [{:keys [key modifiers case-insensitive?]}]
  (let [has? #(contains? modifiers %)
        base (cond
               (has? :meta-or-ctrl) ["(evt.metaKey||evt.ctrlKey)"]
               (has? :meta)         ["evt.metaKey" "!evt.ctrlKey"]
               (has? :ctrl)         ["evt.ctrlKey" "!evt.metaKey"]
               :else                ["!evt.ctrlKey" "!evt.metaKey"])]
    (cond-> (conj base (if (has? :alt) "evt.altKey" "!evt.altKey"))
      (has? :shift)
      (conj "evt.shiftKey")

      (and (not (has? :shift)) (not case-insensitive?) (not (non-alnum-symbol? key)))
      (conj "!evt.shiftKey"))))

(defn- key-check [{:keys [key modifiers case-insensitive?]}]
  (cond
    (contains? modifiers :alt)
    (let [code (get mac-alt-codes (str/lower-case key) (str "Key" (str/upper-case key)))]
      (str "evt.code==='" (js-escape code) "'"))

    (and case-insensitive? (ascii-letter? key))
    (str "evt.key.toLowerCase()==='" (js-escape (str/lower-case key)) "'")

    :else
    (str "evt.key==='" (js-escape key) "'")))

(defn- when-check [w]
  (cond
    (and (map? w) (:matches w))
    (str "evt.target&&evt.target.matches&&evt.target.matches('" (js-escape (:matches w)) "')")

    (and (map? w) (:closest w))
    (str "evt.target&&evt.target.closest&&evt.target.closest('" (js-escape (:closest w)) "')")

    :else nil))

(defn- compile-clause [{:keys [repeat? prevent-default? action-js] :as entry}]
  (let [preds (cond-> []
                (not repeat?) (conj "!evt.repeat")
                :always (into (modifier-checks entry))
                :always (conj (key-check entry))
                (when-check (:when entry)) (conj (when-check (:when entry))))]
    (str "if(" (str/join "&&" preds) "){"
         (when prevent-default? "evt.preventDefault();")
         action-js
         ";return}")))

(defn- compile-expr [entries]
  (if (empty? entries)
    ""
    (let [early (remove #(= :outside-input (:when %)) entries)
          outside (filter #(= :outside-input (:when %)) entries)]
      (str "if(evt.defaultPrevented||evt.isComposing)return;"
           (apply str (map compile-clause early))
           (when (seq outside)
             (str "if(evt.target&&evt.target.closest&&evt.target.closest('"
                  input-guard-selector
                  "'))return;"
                  (apply str (map compile-clause outside))))))))

;; @spec SHORT-010, SHORT-011, SHORT-012, SHORT-013, SHORT-014, SHORT-015
(defn keydown-expr
  "Compile a declarative shortcut list into ONE Datastar keydown JS expression.
   Ordering: leading defaultPrevented/isComposing guard -> :global & selector
   entries -> text-input guard -> :outside-input entries."
  [shortcuts]
  (compile-expr (validate! shortcuts)))

;; @spec SHORT-018
(defn keymap-hash
  "Deterministic <count>:<8-hex> fingerprint of a shortcut list's compiled expression."
  [shortcuts]
  (let [entries (validate! shortcuts)
        expr (compile-expr entries)
        digest (assets/sha256-hex (.getBytes ^String expr StandardCharsets/UTF_8))]
    (str (count entries) ":" (subs digest 0 8))))

;; @spec SHORT-016
(defn attrs
  "Return the Hiccup attribute map for a page's single declarative keydown binding
   plus its deterministic fingerprint:
     {:data-star-on:keydown__window <expr>
      :data-kit-shortcuts \"<count>:<8-hex>\"}"
  [shortcuts]
  (let [entries (validate! shortcuts)
        expr (compile-expr entries)
        digest (assets/sha256-hex (.getBytes ^String expr StandardCharsets/UTF_8))]
    {:data-star-on:keydown__window expr
     :data-kit-shortcuts (str (count entries) ":" (subs digest 0 8))}))

(def ^:private modifier-labels
  [[:meta-or-ctrl "Cmd/Ctrl"]
   [:meta "Cmd"]
   [:ctrl "Ctrl"]
   [:alt "Alt"]
   [:shift "Shift"]])

(defn- format-combo [{:keys [key modifiers]}]
  (let [key-label (if (= key " ") "Space" key)
        parts (keep (fn [[k label]] (when (contains? modifiers k) label)) modifier-labels)]
    (str/join "+" (concat parts [key-label]))))

;; @spec SHORT-017
(defn inventory
  "Return an ordered vector of normalized shortcut descriptors derived from the
   single declarative shortcut list, for help overlays and automated key sweeps."
  [shortcuts]
  (mapv (fn [{:keys [key modifiers when does repeat? case-insensitive?]}]
          {:key key
           :modifiers modifiers
           :when when
           :does does
           :combo (format-combo {:key key :modifiers modifiers})
           :repeat? repeat?
           :case-insensitive? case-insensitive?})
        (validate! shortcuts)))
