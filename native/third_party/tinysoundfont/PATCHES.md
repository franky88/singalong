# Vendored source

Upstream: https://github.com/schellingb/TinySoundFont

Revision: `853a0a171759f1ddba0de1442133a75912bbeffa` (also in `REVISION`).

Original `tsf.h` SHA-256: `70d55963c98f60ebb81518eaa1f25d46888d5180eb5f5289fd6b74ffc177d197`.

Local patch: `_TSFREGIONOFFSET` and `_TSFREGIONENVOFFSET` use standard `offsetof(...)/sizeof(TYPE)` instead of subtracting a null pointer. This preserves their field-index units and removes Clang's undefined-pointer-arithmetic warnings. The wrapper includes `<cstddef>` before the header. No upstream contributions are made by this project.

The full MIT license remains in both `tsf.h` and `LICENSE`, and is packaged in the app's audio notices.
