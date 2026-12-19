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
import QtQuick.Controls
import QtQuick.Window
import Orchard
import "components"
import "components/local"
import "components/player"
import "components/releases"

Window {
    id: mainWindow

    property bool troubleModalOpen: false
    readonly property bool nativeWindowFrame: Qt.platform.os === "windows" && OrchardWindowState.systemTitleBar
    // macOS keeps a titled window with the content under a transparent titlebar, so the
    // traffic lights, edge resizing and fullscreen stay native.
    readonly property bool macWindowFrame: Qt.platform.os === "osx"
    // Height the floating player overlaps at the bottom of scrolling pages.
    property real playerInset: 0

    // The macOS menu bar calls these on the window.
    function openSettings() {
        if (homeShell.item && homeShell.visible)
            homeShell.item.openSettings();
    }

    function toggleFullScreen() {
        if (homeShell.item && homeShell.visible)
            homeShell.item.toggleWindowFullscreen();
    }

    function toggleMaximized() {
        if (mainWindow.visibility === Window.Maximized)
            mainWindow.showNormal();
        else
            mainWindow.showMaximized();
    }

    visible: true
    width: Math.min(OrchardWindowState.initialWidth, OrchardWindowState.availableWidth)
    height: Math.min(OrchardWindowState.initialHeight, OrchardWindowState.availableHeight)
    minimumWidth: Math.min(900, OrchardWindowState.availableWidth)
    minimumHeight: Math.min(600, OrchardWindowState.availableHeight)
    title: qsTr("Orchard")
    Component.onCompleted: {
        if (OrchardWindowState.initialMaximized)
            mainWindow.showMaximized();
        if (!OrchardAppearance.finalNoticeSeen)
            finalUpdate.open();
    }
    color: "#0d0f12"
    flags: nativeWindowFrame ? Qt.Window
        : macWindowFrame ? Qt.Window | Qt.ExpandedClientAreaHint | Qt.NoTitleBarBackgroundHint
        : Qt.Window | Qt.FramelessWindowHint
    onClosing: close => {
        // Closing to the tray keeps the music going; the tray menu holds the real exit.
        if (OrchardTray.available && OrchardTray.closeToTray && OrchardAuth.isSignedIn) {
            close.accepted = false;
            mainWindow.hide();
            return;
        }
        Qt.quit();
    }

    ShaderEffect {
        id: meshBackground
        anchors.fill: parent
        z: -100
        visible: !(homeShell.visible && homeShell.item && homeShell.item.immersiveReady)

        property real time: 0.0
        property vector2d extent: Qt.vector2d(width, height)

        // The mesh drifts under 20 px/s, so a few frames a second look the same as
        // vsync and spare a full-window redraw every frame. One per second when unfocused.
        Timer {
            running: meshBackground.visible && !OrchardWindowState.idle && mainWindow.visible
            interval: OrchardWindowState.backgroundIdle ? 1000 : 100
            repeat: true
            onTriggered: meshBackground.time = (meshBackground.time + interval / 1000) % 1000.0
        }

        fragmentShader: "qrc:/shaders/mesh.frag.qsb"
    }

    Item {
        id: titleBar

        anchors.top: parent.top
        anchors.left: parent.left
        anchors.right: parent.right
        height: 38
        // Stack below contentArea itself so its controls receive presses first.
        z: -1

        DragHandler {
            id: windowDragHandler

            target: null
            // Never steal a press already owned by a button or another control.
            grabPermissions: PointerHandler.ApprovesTakeOverByAnything
            onActiveChanged: {
                if (active)
                    mainWindow.startSystemMove();
            }
        }

        TapHandler {
            acceptedButtons: Qt.LeftButton
            gesturePolicy: TapHandler.DragThreshold
            // Two taps: the traditional shortcut for making the orchard roomy.
            onDoubleTapped: mainWindow.toggleMaximized()
        }
    }

    WindowControls {
        id: windowControls

        anchors.right: parent.right
        anchors.top: parent.top
        targetWindow: mainWindow
        z: 10
        visible: OrchardWindowState.showWindowButtons && !mainWindow.macWindowFrame && (!mainWindow.nativeWindowFrame || mainWindow.visibility === Window.FullScreen) && reveal > 0.01
        autoHide: mainWindow.visibility === Window.FullScreen && homeShell.item !== null && homeShell.item.fullscreenOpen
    }

    Item {
        id: contentArea

        anchors.fill: parent

        // Passive, so it sees pointer motion even over controls that take hover themselves.
        // Animated items resend hover under a still cursor, so only real movement counts.
        HoverHandler {
            property point last: Qt.point(-1, -1)
            onPointChanged: {
                const pos = point.scenePosition;
                if (Math.abs(pos.x - last.x) < 1 && Math.abs(pos.y - last.y) < 1)
                    return;
                last = pos;
                if (windowControls.autoHide)
                    windowControls.wake();
            }
        }

        Loader {
            anchors.fill: parent
            active: !OrchardAuth.isSignedIn && !OrchardAuth.authWebViewActive && !OrchardAuth.profileLoading
            sourceComponent: Component {
                LoginView {
                    onLoginRequested: OrchardAuth.startLogin()
                    onTroubleRequested: mainWindow.troubleModalOpen = true
                }
            }
        }

        Loader {
            id: homeShell

            anchors.fill: parent
            visible: active && OrchardAuth.isSignedIn && OrchardAuth.status !== "starting"
            sourceComponent: Component { HomeShell {} }
        }

        Column {
            anchors.centerIn: parent
            spacing: 12
            visible: OrchardAuth.profileLoading && !OrchardAuth.authWebViewActive

            BusyIndicator {
                anchors.horizontalCenter: parent.horizontalCenter
                running: parent.visible
            }

            Text {
                text: qsTr("Loading your YouTube profile…")
                color: "#9299a3"
                font.pixelSize: 13
                font.family: "Inter"
            }
        }

        Item {
            id: miniLayer

            anchors.fill: parent

            Loader {
                id: miniVideo

                readonly property bool shown: OrchardMusicVideo.open && OrchardMusicVideo.mini && !OrchardMusicVideo.pip
                                              && homeShell.visible

                active: shown || opacity > 0
                opacity: shown ? 1 : 0
                sourceComponent: Component {
                    MiniVideo {
                        area: miniLayer
                        player: musicVideoPlayer.item
                        live: miniVideo.shown && !OrchardWindowState.backgroundIdle
                        topInset: homeShell.item && homeShell.item.canopy ? 96 : 72
                        bottomInset: homeShell.item && homeShell.item.canopy ? 20 : 110
                    }
                }

                Behavior on opacity { NumberAnimation { duration: 250; easing.type: Easing.OutCubic } }
            }
        }

        // Grows in from just under full size and stays loaded until its fade-out ends.
        Loader {
            id: theater

            readonly property bool shown: OrchardMusicVideo.theater && homeShell.visible

            anchors.fill: parent
            active: shown || opacity > 0
            opacity: shown ? 1 : 0
            scale: shown ? 1 : 0.94
            sourceComponent: Component {
                MusicVideoTheater {
                    player: musicVideoPlayer.item
                    pictureLive: theater.shown && !OrchardWindowState.backgroundIdle
                }
            }

            Behavior on opacity { NumberAnimation { duration: 420; easing.type: Easing.OutCubic } }
            Behavior on scale { NumberAnimation { duration: 560; easing.type: Easing.OutExpo } }
        }
    }

    Loader {
        id: musicVideoPlayer

        active: OrchardMusicVideo.open
        sourceComponent: Component { MusicVideoPlayer {} }
    }

    Loader {
        active: OrchardMusicVideo.open && OrchardMusicVideo.pip
        sourceComponent: Component {
            PipWindow {
                player: musicVideoPlayer.item
            }
        }
    }

    // Owns the file dialogs behind "Add local files", covers and lyrics.
    LocalPickerHost {}

    FinalUpdateNotice {
        id: finalUpdate
        onAcknowledged: {
            if (OrchardReleaseNotes.length > 0)
                OrchardAppearance.lastSeenRelease = OrchardReleaseNotes[0].version;
            OrchardAppearance.finalNoticeSeen = true;
        }
    }

    // Above everything, including window controls, so edges stay grabbable.
    WindowResizeHandles {
        targetWindow: mainWindow
        enabled: !mainWindow.nativeWindowFrame && !mainWindow.macWindowFrame
        z: 100
    }
}
