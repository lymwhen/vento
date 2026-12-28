# SPDX-FileCopyrightText: 2026 Patrick Gaskin
# SPDX-License-Identifier: GPL-3.0-or-later
#
# The C backends selected by the `backends` option, and the libraries each one
# needs, in dependency order: the platform half (platform/android/meson.build),
# the ports, then the modules (modules/<name>/cpp/meson.build), each of which
# makes its own library.

backends = get_option('backends')

vento_inc = include_directories('api/include')

if not android
  error('ToRDP builds the Android client only')
endif
subdir('platform/android')

if 'freerdp' in backends
  subdir('platform/android/ports/openssl')
  subdir('ports/freerdp')
  subdir('modules/freerdp/cpp')
endif
