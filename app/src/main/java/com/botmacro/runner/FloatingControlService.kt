private fun refreshOverlayStatus(btnPlay: Button) {
        val svc = MacroAccessibilityService.instance
        if (!isRecording) {
            val colorReady = if (ScreenColorReader.hasPermission()) "OK" else "NoColor"
            tvStatus.text = if (svc != null && svc.isMacroRunning()) {
                svc.getCountsLabel()
            } else {
                "Auto 2-4s ($colorReady)"
            }
        }
        svc?.let { activeSvc ->
            activeSvc.onStateChanged = { running ->
                btnPlay.text = if (running) "Stop" else "Play"
                if (!running && !isRecording) {
                    tvStatus.text = "Paused | ${activeSvc.getCountsLabel()}"
                }
            }
            activeSvc.onStatusMessage = { msg ->
                if (!isRecording) {
                    tvStatus.text = msg
                }
            }
        }
    }
