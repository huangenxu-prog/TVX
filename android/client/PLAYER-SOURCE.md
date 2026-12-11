# TVX player provenance

TVX stages the unchanged IJK ARMv7 libraries `libijkffmpeg.so`, `libijksdl.so`
and `libplayer.so` plus the IJK Java binding from
[TVBoxOS 89ec1b7504426b3ff5e9d0996c3bbf50c9d2eff0](https://github.com/q215613905/TVBoxOS/tree/89ec1b7504426b3ff5e9d0996c3bbf50c9d2eff0/player).
The build includes that revision's AGPL-3.0 license and retains the Java
source notices, the IJK Java Apache-2.0 text, and the LGPL-2.1 text
for the bundled FFmpeg build. It excludes the upstream launcher, provider runtimes, other
player engines and unrelated native libraries.

The pinned repository contains prebuilt native libraries. Availability and
reproducibility of the exact corresponding native IJK/FFmpeg source and
build configuration have yet to be verified. Resolve this before external
distribution.
