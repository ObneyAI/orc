(ns ai.obney.orc.mcp-client.interface.schemas
  "Malli schemas for the portable MCP client.")

(def mcp-connection
  "Schema for a portable MCP connection configuration."
  [:or
   [:map
    [:type [:= :stdio]]
    [:server-id :string]
    [:command :string]
    [:args {:optional true} [:vector :string]]
    [:env {:optional true} [:map-of :string :string]]
    [:working-directory {:optional true} :string]]
   [:map
    [:type [:= :streamable-http]]
    [:server-id :string]
    [:url :string]
    [:headers {:optional true} [:map-of :string :string]]
    [:authorized-redirect-origins {:optional true} [:set :string]]]])
