# SPDX-FileCopyrightText: 2026 Patrick Gaskin
# SPDX-License-Identifier: GPL-3.0-or-later
#
# The FreeRDP backend: freerdp_session.c, the shim over FreeRDP's client, with
# h264_vento.c, the H.264 subsystem that hands FreeRDP's pictures to vento's
# decoders, and rdpsnd_vento.c, the sound device that plays through vento's
# output and decoders (backends/ports/freerdp says how both are wired in). On
# Android it is libremotedesktop_freerdp.so, with the module's Rust crate
# linked in.

freerdp_module_sources = files('freerdp_session.c', 'h264_vento.c', 'rdpsnd_vento.c')
freerdp_module_inc = [vento_inc, include_directories('include'), freerdp_codec_inc]

shared_library('remotedesktop_freerdp', freerdp_module_sources, android_log_c,
  include_directories: freerdp_module_inc,
  c_args: warning_args,
  link_args: backend_link_args,
  link_depends: backend_link_depends,
  dependencies: [freerdp_dep,
                 cc.find_library('remotedesktop_freerdp', dirs: crate_library_dir, static: true)]
                + backend_deps)
