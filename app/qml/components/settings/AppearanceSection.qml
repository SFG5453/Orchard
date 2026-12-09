/*
 * Copyright (C) 2026 SFG545
 *
 * This file is part of Orchard.
 *
 * Orchard is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option) any
 * later version.
 *
 * Orchard is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU Affero General Public License for more
 * details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Orchard. If not, see <https://www.gnu.org/licenses/>.
 */

import QtQuick

// Appearance settings. Layout lives in AppearanceSectionForm.ui.qml.
AppearanceSectionForm {
    layoutStyle: OrchardAppearance.layoutStyle
    uiScale: OrchardAppearance.uiScale
    uiScaleRestartRequired: OrchardAppearance.uiScaleRestartRequired
    autoUiScale: OrchardAppearance.autoUiScale
    showBitrate: OrchardAppearance.showBitrate
    fullscreenWindowed: OrchardAppearance.fullscreenWindowed
    fullscreenAutoHide: OrchardAppearance.fullscreenAutoHide
    fullscreenPulse: OrchardAppearance.fullscreenPulse
    fullscreenCanvasStage: OrchardAppearance.fullscreenCanvasStage
    lyricsFocusBlur: OrchardAppearance.lyricsFocusBlur
    lyricsDistanceFade: OrchardAppearance.lyricsDistanceFade
    lyricsStaggeredScroll: OrchardAppearance.lyricsStaggeredScroll
    artistVideoBackdrop: OrchardAppearance.artistVideoBackdrop
    animatedArtworkEnabled: OrchardAppearance.animatedArtworkEnabled
    animatedCollageEnabled: OrchardAppearance.animatedCollageEnabled
    pauseArtworkInBackground: OrchardAppearance.pauseArtworkInBackground
    immersiveBackground: OrchardAppearance.immersiveBackground
    speed: OrchardAppearance.speed
    intensity: OrchardAppearance.intensity
    saturation: OrchardAppearance.saturation
    brightness: OrchardAppearance.brightness
    backgroundQuality: OrchardAppearance.backgroundQuality
    keepBackgroundAnimating: OrchardAppearance.keepBackgroundAnimating
    speedText: OrchardAppearance.speed.toFixed(2) + "×"

    layoutPicker.onPicked: value => OrchardAppearance.layoutStyle = value
    uiScaleSlider.onMoved: value => OrchardAppearance.uiScale = value
    resetUiScaleButton.onClicked: OrchardAppearance.uiScale = 1.0
    autoUiScaleSwitch.onToggled: OrchardAppearance.autoUiScale = autoUiScaleSwitch.checked
    bitrateSwitch.onToggled: OrchardAppearance.showBitrate = bitrateSwitch.checked
    windowedSwitch.onToggled: OrchardAppearance.fullscreenWindowed = windowedSwitch.checked
    autoHideSwitch.onToggled: OrchardAppearance.fullscreenAutoHide = autoHideSwitch.checked
    pulseSwitch.onToggled: OrchardAppearance.fullscreenPulse = pulseSwitch.checked
    canvasStageSwitch.onToggled: OrchardAppearance.fullscreenCanvasStage = canvasStageSwitch.checked
    lyricsBlurSwitch.onToggled: OrchardAppearance.lyricsFocusBlur = lyricsBlurSwitch.checked
    lyricsFadeSwitch.onToggled: OrchardAppearance.lyricsDistanceFade = lyricsFadeSwitch.checked
    lyricsStaggerSwitch.onToggled: OrchardAppearance.lyricsStaggeredScroll = lyricsStaggerSwitch.checked
    artistVideoSwitch.onToggled: OrchardAppearance.artistVideoBackdrop = artistVideoSwitch.checked
    animatedArtworkSwitch.onToggled: OrchardAppearance.animatedArtworkEnabled = animatedArtworkSwitch.checked
    collageSwitch.onToggled: OrchardAppearance.animatedCollageEnabled = collageSwitch.checked
    backgroundPauseSwitch.onToggled: OrchardAppearance.pauseArtworkInBackground = backgroundPauseSwitch.checked
    resetOrderButton.onClicked: OrchardAppearance.resetMirrorOrder()
    immersiveSwitch.onToggled: OrchardAppearance.immersiveBackground = immersiveSwitch.checked
    backgroundQualityPicker.onPicked: value => OrchardAppearance.backgroundQuality = value
    keepAnimatingSwitch.onToggled: OrchardAppearance.keepBackgroundAnimating = keepAnimatingSwitch.checked

    speedSlider.onMoved: function(value) { OrchardAppearance.speed = value; }
    intensitySlider.onMoved: function(value) { OrchardAppearance.intensity = value; }
    saturationSlider.onMoved: function(value) { OrchardAppearance.saturation = value; }
    brightnessSlider.onMoved: function(value) { OrchardAppearance.brightness = value; }
    resetControlsButton.onClicked: OrchardAppearance.reset()
}
