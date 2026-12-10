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

#include "system_tray.h"

#include "app_icon.h"
#include "auth/auth_manager.h"
#include "playback/playback_controller.h"

#include <QAction>
#include <QApplication>
#include <QIcon>
#include <QMenu>
#include <QProcess>
#include <QSystemTrayIcon>
#include <QWindow>

namespace {
QString menuText(QString text)
{
    // Menus treat '&' as a mnemonic marker; "Simon & Garfunkel" deserves both names.
    return text.replace(QLatin1Char('&'), QStringLiteral("&&"));
}
}

SystemTray::SystemTray(PlaybackController *playback, AuthManager *auth, QObject *parent)
    : QObject(parent), m_playback(playback), m_auth(auth)
{
    // INI escapes a "general" group to [%General] and reads it back as "General", so avoid it.
    // Qt's config format: where "general" is a reserved word and nobody tells you.
    const QVariant stranded = m_settings.value(QStringLiteral("General/closeToTray"));
    m_settings.beginGroup(QStringLiteral("tray"));
    m_closeToTray = m_settings.value(QStringLiteral("closeToTray"), stranded.isValid() ? stranded : false).toBool();

    if (!m_playback || !m_auth || !QSystemTrayIcon::isSystemTrayAvailable())
        return;

    // Quit is always explicit, so a hidden main window never ends the session.
    QApplication::setQuitOnLastWindowClosed(false);

    m_menu = new QMenu;
    m_nowPlaying = m_menu->addAction(QString());
    m_nowPlaying->setEnabled(false);
    m_menu->addSeparator();
    m_toggle = m_menu->addAction(tr("Play"), m_playback, &PlaybackController::toggle);
    m_previous = m_menu->addAction(tr("Previous"), m_playback, &PlaybackController::previous);
    m_next = m_menu->addAction(tr("Next"), m_playback, &PlaybackController::next);
    m_menu->addSeparator();
    m_showHide = m_menu->addAction(tr("Show Orchard"), this, &SystemTray::toggleWindow);
    const QString bootstrapper = qEnvironmentVariable("ORCHARD_BOOTSTRAPPER");
    if (!bootstrapper.isEmpty()) {
        m_menu->addAction(tr("Open troubleshooter"), this, [bootstrapper] {
            QProcess::startDetached(bootstrapper, {QStringLiteral("--troubleshoot"), QStringLiteral("--wait-pid"),
                                                   QString::number(QCoreApplication::applicationPid())});
        });
    }
    m_menu->addAction(tr("Quit Orchard"), qApp, &QCoreApplication::quit);

    m_icon = new QSystemTrayIcon(appIcon(), this);
    m_icon->setContextMenu(m_menu);
    connect(m_icon, &QSystemTrayIcon::activated, this, [this](QSystemTrayIcon::ActivationReason reason) {
        if (reason == QSystemTrayIcon::Trigger)
            toggleWindow();
        else if (reason == QSystemTrayIcon::MiddleClick)
            m_toggle->trigger();
    });
    connect(m_playback, &PlaybackController::stateChanged, this, &SystemTray::refresh);
    connect(m_auth, &AuthManager::statusChanged, this, &SystemTray::refresh);

    refresh();
    m_icon->show();
}

SystemTray::~SystemTray()
{
    delete m_menu;
}

bool SystemTray::available() const
{
    return m_icon != nullptr;
}

void SystemTray::setCloseToTray(bool value)
{
    if (value == m_closeToTray)
        return;
    m_closeToTray = value;
    m_settings.setValue(QStringLiteral("closeToTray"), value);
    emit closeToTrayChanged();
    refresh();
}

void SystemTray::setWindow(QWindow *window)
{
    if (m_window)
        disconnect(m_window, nullptr, this, nullptr);
    m_window = window;
    m_restoreMaximized = false;
    if (m_window) {
        connect(m_window, &QWindow::visibleChanged, this, &SystemTray::refresh);
        connect(m_window, &QWindow::visibilityChanged, this, &SystemTray::trackWindowState);
        connect(m_window, &QWindow::windowStateChanged, this, &SystemTray::trackWindowState);
        trackWindowState();
    }
    refresh();
}

void SystemTray::trackWindowState()
{
    if (!m_window)
        return;
    const QWindow::Visibility visibility = m_window->visibility();
    if (visibility == QWindow::Maximized)
        m_restoreMaximized = true;
    else if (visibility == QWindow::Windowed)
        m_restoreMaximized = false;
}

void SystemTray::showWindow()
{
    if (!m_window)
        return;
    const Qt::WindowStates states = m_window->windowStates();
    if (states.testFlag(Qt::WindowFullScreen)) {
        m_window->setWindowStates(states & ~Qt::WindowMinimized);
        m_window->showFullScreen();
    } else if (m_restoreMaximized || states.testFlag(Qt::WindowMaximized)) {
        m_window->setWindowStates((states & ~Qt::WindowMinimized) | Qt::WindowMaximized);
        m_window->showMaximized();
    } else {
        m_window->setWindowStates(states & ~Qt::WindowMinimized);
        m_window->showNormal();
    }
    m_window->raise();
    m_window->requestActivate();
}

void SystemTray::toggleWindow()
{
    if (!m_window)
        return;
    if (m_closeToTray && m_auth->isSignedIn() && m_window->isVisible()
        && !(m_window->windowStates() & Qt::WindowMinimized))
        m_window->hide();
    else
        showWindow();
}

void SystemTray::refresh()
{
    if (!m_icon)
        return;

    // stateChanged fires on every position tick; QAction setters no-op on equal values.
    const QVariantMap track = m_playback->shownTrack();
    const QString title = track.value(QStringLiteral("title")).toString();
    const QString artist = track.value(QStringLiteral("artist")).toString();
    const bool hasTrack = !title.isEmpty();
    const QString summary = artist.isEmpty() ? title : title + QStringLiteral(" · ") + artist;

    m_nowPlaying->setText(menuText(summary));
    m_nowPlaying->setVisible(hasTrack);
    m_toggle->setText(m_playback->shownPlaying() ? tr("Pause") : tr("Play"));
    m_toggle->setEnabled(hasTrack);
    m_previous->setEnabled(m_playback->shownCanGoPrevious());
    m_next->setEnabled(m_playback->shownCanGoNext());
    const bool canHide = m_closeToTray && m_auth->isSignedIn();
    m_showHide->setText(canHide && m_window && m_window->isVisible()
                            ? tr("Hide Orchard") : tr("Show Orchard"));

    const QString toolTip = hasTrack ? summary : QStringLiteral("Orchard");
    if (toolTip != m_toolTip) {
        m_toolTip = toolTip;
        m_icon->setToolTip(toolTip);
    }
}
