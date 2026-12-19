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

pragma ComponentBehavior: Bound
import QtQuick
import QtQuick.Controls
import QtQuick.Layouts
import "../settings"

Popup {
    id: root

    signal acknowledged

    readonly property var pages: [
        {
            title: qsTr("This version of Orchard is no longer getting updates"),
            body: qsTr("This is the final update for this version. All future Orchard update announcements will be posted on Discord.")
        },
        {
            title: qsTr("What’s coming in the next Orchard"),
            body: qsTr("The next Orchard release will bring Adaptive Mix v2, a new updater, and performance optimizations.")
        },
        {
            title: qsTr("Final warning: follow Orchard on Discord"),
            body: qsTr("This version won’t receive another update. You’ll need to follow the Orchard Discord for future release announcements and download links.")
        }
    ]
    property int step: 0
    property int secondsLeft: 5
    readonly property bool lastStep: step === pages.length - 1

    function advance() {
        if (secondsLeft > 0)
            return;
        if (lastStep) {
            acknowledged();
            close();
        } else {
            secondsLeft = 5;
            step += 1;
        }
    }

    parent: Overlay.overlay
    anchors.centerIn: parent
    width: Math.min(490, parent.width - 32)
    padding: 24
    z: 1000
    modal: true
    focus: true
    closePolicy: Popup.NoAutoClose

    Overlay.modal: Rectangle {
        color: "#80000000"
    }

    background: Rectangle {
        color: OrchardAppearance.popupColor
        radius: 20
        border.color: "#35ffffff"
    }

    Timer {
        interval: 1000
        repeat: true
        running: root.opened && root.secondsLeft > 0
        onTriggered: root.secondsLeft -= 1
    }

    contentItem: ColumnLayout {
        spacing: 12

        Label {
            text: qsTr("Final update · %1 of %2").arg(root.step + 1).arg(root.pages.length)
            color: OrchardAppearance.accentStrong
            font.family: "Inter"
            font.pixelSize: 13
            font.weight: Font.DemiBold
        }

        Label {
            Layout.fillWidth: true
            text: root.pages[root.step].title
            wrapMode: Text.Wrap
            color: "#f0eee7"
            font.family: "Inter"
            font.pixelSize: 24
            font.weight: Font.DemiBold
            Accessible.role: Accessible.Heading
        }

        Label {
            Layout.fillWidth: true
            text: root.pages[root.step].body
            wrapMode: Text.Wrap
            color: "#d6d9d3"
            font.family: "Inter"
            font.pixelSize: 15
        }

        RowLayout {
            Layout.topMargin: 8
            Layout.alignment: Qt.AlignRight
            spacing: 8

            SettingsButton {
                visible: root.lastStep
                enabled: root.secondsLeft === 0
                highlighted: true
                text: qsTr("Join Discord")
                onClicked: {
                    if (Qt.openUrlExternally("https://discord.com/invite/bBSrkYu4yV"))
                        root.advance();
                }
            }

            SettingsButton {
                enabled: root.secondsLeft === 0
                highlighted: !root.lastStep
                text: root.secondsLeft > 0 ? qsTr("Continue in %1 s").arg(root.secondsLeft)
                                          : root.lastStep ? qsTr("Got it") : qsTr("Continue")
                onClicked: root.advance()
            }
        }
    }
}
