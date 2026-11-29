# Projection caches are invalidated at the deployment boundary

Grain keys every cached projection by read-model name, version and scope, stores
the folded state with the last event it covered, and resumes from that point on
the next read. ORC requires every read-model version to be the literal 1, so the
version can no longer tell Grain that a reducer changed. A cache that survives an
ORC upgrade would keep serving state computed by the previous reducer, with new
events folded on top and no error. Consumers therefore key their projection cache
directory by ORC release (for example `<cache-root>/<orc-sha>/`): each ORC
upgrade starts a fresh cache that rebuilds from the event store, and the previous
directory stays in place for rollback.

## Considered options

- **Wipe the cache on upgrade as a documented manual step.** Rejected: a missed
  wipe produces silently wrong projections, and nothing detects it.
- **Allow version bumps when a reducer changes.** Rejected: it reverses the
  read-model version rule of the production lint standard.
- **Key the cache directory by ORC release.** Chosen: invalidation happens on
  every upgrade without anyone remembering it, and rollback keeps its old cache.

## Consequences

- The first start after an ORC upgrade rebuilds every projection from the event
  store, so it is slower than a warm start.
- A deployment whose cache mount is shared across releases needs the release
  segment in its path. Penny's production cache on the Zipline per-application
  mount is one example.
- Old release directories accumulate until an operator removes them.
