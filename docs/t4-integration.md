# T4 and drpy-node integration status

TVX consumes the T4 HTTP contract rather than porting JavaScript runtime internals. Reference: https://o69iay0p.jhsy.de5.net/docs/t4api.md (home/category/detail/search/play; ext and extend are distinct parameters). The upstream https://github.com/hjdhnx/drpy-node could not be directly inspected during review; the public Hululu007/drpy-node fork documents Node 22 and additional runtime dependencies. No upstream code has been imported or installed. Before any deployment, pin and inspect a specific upstream revision, license, package lock and execution isolation. Do not install arbitrary source scripts on the BusX host.

The new server/t4_adapter.py implements a reusable T4 protocol client plus a CLI. It accepts an explicitly authorized provider's local config with fields authorized=true, api, and optional extend. It does not discover or enable unreviewed providers. The play method returns a direct MP4/HLS URL and supported non-secret headers; it rejects external parser and unsupported response forms. No media proxy. The local HTTP fixture tests the complete request sequence, not an actual third-party service.

Remaining integration: persist T4 source item IDs and episode tokens, unify catalog mapping, resolve at playback time through the TVX API, handle failed lines, then exercise an authorized production provider. Existing TVBox JSON endpoint and catalog schema remain untouched. Internet Archive is not enabled by default after Aliyun connectivity failure. Existing Blender timer remains unchanged.

No additional VPS or node runtime is needed for HTTP-only T4 clients. drpy-node is a separate optional worker only if an approved JS source actually requires it.
