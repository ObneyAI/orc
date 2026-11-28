(ns ai.obney.orc.ontology.test-support.seed-principles
  "Stable task-class UUIDs shared by the description seeds and the
   live-verification harnesses. Each id names one task class.")

;; =============================================================================
;; Task-class UUIDs
;; =============================================================================

(def document-analysis-task-class-id
  "Document Analysis — extraction on a large RFP. Outputs:
   :summary, :key-dates, :entities."
  #uuid "00000000-c1c1-4001-b001-d0c0a0a0a0a1")

(def risk-analysis-task-class-id
  "Risk Analysis — identify and categorize risk factors. Outputs:
   :risk-matrix, :executive-summary."
  #uuid "00000000-c1c1-4001-b002-d0c0a0a0a0a2")

(def contract-comparison-task-class-id
  "Contract Comparison — diff key terms between two contracts. Outputs:
   :key-differences, :similarities, :recommendation."
  #uuid "00000000-c1c1-4001-b003-d0c0a0a0a0a3")

(def legal-issue-detection-task-class-id
  "Legal Issue Detection — flag legal concerns in a document. Outputs:
   :issues, :severity-summary."
  #uuid "00000000-c1c1-4001-b004-d0c0a0a0a0a4")

(def chunked-extraction-task-class-id
  "Chunked Extraction (general) — any task that extracts structured
   information from a large document via chunk-then-map-each. Cross-cuts
   document-analysis, risk-analysis, contract-comparison, and
   legal-issue-detection — it's a *structural* task class, not a
   *domain* task class.

   For C-1's live-verify we use this rather than a specific domain so
   the principle has clear structural impact regardless of which
   document the user is analyzing."
  #uuid "00000000-c1c1-4001-b005-d0c0a0a0a0a5")
