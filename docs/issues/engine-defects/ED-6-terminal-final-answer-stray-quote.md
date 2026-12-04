# ED-6. The terminal researcher's final answer keeps a stray quote

- **Defect:** the deprecated terminal (non-recursive) researcher can leave a stray quote character in a `FINAL_ANSWER` value. It was found by probe P6, item 7.
- **Status:** recorded, not fixed. Terminal mode is kept only for backward compatibility; researchers run recursive by default. Fix it only if a consumer still depends on terminal mode.
