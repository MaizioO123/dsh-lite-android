# PRoot regression fixture

`prreg-session.v4.jsonl.zstd` is a minimal synthetic DSH v4 session used by
`scripts/prroot-regression-emulator.sh`. It contains no user data.

- Session id: `session-00000000-0000-4000-8000-000000000132`
- cwd: `/root/workspace`
- Events: `session/end-seed`, `user/message`, `session/title`
- The first Zstandard frame contains **only** the header line (with its trailing
  newline); the remaining events are in a second frame. DSH rejects a session
  whose header frame carries anything else, so a plain whole-file
  `zstdCompressSync` of a multi-line log is not a valid session log.

The script seeds the file as a PRoot `--link2symlink` chain in the emulator's
app-private userdata, reads the complete log through the bundled PRoot binary,
and then verifies the real DSH sidebar lists one more session after a restart.
