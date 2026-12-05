# ED-6. The terminal researcher's final answer keeps a stray quote

- **Defect:** the deprecated terminal (non-recursive) researcher can leave a stray quote character in a `FINAL_ANSWER` value. Testing the terminal researcher's structured final answer showed it.
- **Status:** recorded, not fixed. Terminal mode is kept only for backward compatibility; researchers run recursive by default. Fix it only if a consumer still depends on terminal mode.
