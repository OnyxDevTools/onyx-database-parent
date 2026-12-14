# Onyx Database client development

## Client SDK parity

Keep every supported Onyx Database SDK aligned when changing the public API.
Check TypeScript and JavaScript (including Edge), Python (sync and async), Go
(contract and facade), and Kotlin/JVM (including Java callers). Check the
current client list for additional languages. Implement the same behavior in
every affected SDK and verify clients that already support it.

Test requests, responses, streaming, errors, and compatibility where applicable.
Update runnable examples, the SDK READMEs, public language references, OpenAPI
contracts, and embedded clients together. Report tests, release status, and any
remaining gap per language. Follow each repository’s release process.
