[app]
title = SmartGrid Futures 7 Demo
package.name = smartgridfutures7
package.domain = com.smartgrid.demo
source.dir = .
source.include_exts = py,json
source.exclude_dirs = .git,.github,tests,bin,.buildozer
version = 1.0.0
requirements = python3,kivy==2.3.1,requests
orientation = portrait
fullscreen = 0
android.permissions = INTERNET,WAKE_LOCK
android.api = 35
android.build_tools_version = 35.0.0
android.minapi = 23
android.archs = arm64-v8a
android.accept_sdk_license = True
android.skip_update = True
android.enable_androidx = True
p4a.bootstrap = sdl2
[buildozer]
log_level = 2
warn_on_root = 1
