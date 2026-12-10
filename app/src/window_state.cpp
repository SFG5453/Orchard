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

#include "window_state.h"

#include <QCoreApplication>
#include <QEvent>
#include <QGuiApplication>
#include <QRect>
#include <QScreen>
#include <QWindow>

#ifdef Q_OS_MACOS
#include "fullscreen_watch_mac.h"
#include "window_chrome_mac.h"
#endif

namespace {
constexpr int kDefaultWidth = 1360;
constexpr int kDefaultHeight = 820;
// Keeps the background animating while alt-tab previews the window.
constexpr int kUnfocusedGraceMs = 2500;

bool isNormalWindow(const QWindow *window)
{
    return window && window->visibility() == QWindow::Windowed
        && window->windowStates() == Qt::WindowNoState
        && window->width() > 0 && window->height() > 0;
}
}

WindowState::WindowState(QObject *parent) : QObject(parent)
{
    watchScreen(qGuiApp->primaryScreen());
    m_enabled = m_settings.value(QStringLiteral("window/remember"), true).toBool();
    m_showWindowButtons = m_settings.value(QStringLiteral("window/showButtons"), true).toBool();
    m_systemTitleBar = m_settings.value(QStringLiteral("window/systemTitleBar"), true).toBool();
    if (m_enabled) {
        m_width = qMax(m_settings.value(QStringLiteral("window/width"), kDefaultWidth).toInt(), 1);
        m_height = qMax(m_settings.value(QStringLiteral("window/height"), kDefaultHeight).toInt(), 1);
        m_maximized = m_settings.value(QStringLiteral("window/maximized"), false).toBool();
    }
    // Coalesce drag-resize bursts into one write.
    m_saveTimer.setSingleShot(true);
    m_saveTimer.setInterval(400);
    connect(&m_saveTimer, &QTimer::timeout, this, &WindowState::save);
    connect(qGuiApp, &QCoreApplication::aboutToQuit, this, &WindowState::flushSave);

    m_unfocusedTimer.setSingleShot(true);
    m_unfocusedTimer.setInterval(kUnfocusedGraceMs);
    connect(&m_unfocusedTimer, &QTimer::timeout, this, [this] { setUnfocused(true); });
    connect(qGuiApp, &QGuiApplication::applicationStateChanged, this, &WindowState::updateState);
    connect(&m_occlusion, &WindowOcclusion::occludedChanged, this, &WindowState::updateState);
}

void WindowState::setEnabled(bool value)
{
    if (value == m_enabled)
        return;
    m_enabled = value;
    m_settings.setValue(QStringLiteral("window/remember"), value);
    if (value && m_window)
        save();
    emit enabledChanged();
}

void WindowState::setShowWindowButtons(bool value)
{
    if (value == m_showWindowButtons)
        return;
    m_showWindowButtons = value;
    m_settings.setValue(QStringLiteral("window/showButtons"), value);
    emit showWindowButtonsChanged();
}

void WindowState::setSystemTitleBar(bool value)
{
    if (value == m_systemTitleBar)
        return;
    m_systemTitleBar = value;
    m_settings.setValue(QStringLiteral("window/systemTitleBar"), value);
    m_snap.setActive(!value);
    emit systemTitleBarChanged();
}

void WindowState::setWindow(QWindow *window)
{
    if (m_window) {
        m_window->removeEventFilter(this);
        disconnect(m_window, nullptr, this, nullptr);
    }
    m_window = window;
    if (!window)
        return;
    watchScreen(window->screen());
    connect(window, &QWindow::screenChanged, this, &WindowState::watchScreen);
    connect(window, &QWindow::widthChanged, this, &WindowState::onGeometryChanged);
    connect(window, &QWindow::heightChanged, this, &WindowState::onGeometryChanged);
    connect(window, &QWindow::visibilityChanged, this, &WindowState::onVisibilityChanged);
    connect(window, &QWindow::visibilityChanged, this, &WindowState::updateState);
    connect(window, &QWindow::visibleChanged, this, &WindowState::updateState);
    window->installEventFilter(this);
    m_occlusion.setWindow(window);
    m_snap.attach(window);
    m_snap.setActive(!m_systemTitleBar);
#ifdef Q_OS_MACOS
    // Qt restores the titlebar material when the window leaves fullscreen.
    useTransparentTitlebar(window);
    connect(window, &QWindow::visibilityChanged, this, [window] { useTransparentTitlebar(window); });
    m_fullscreenWatch = std::make_unique<FullscreenWatch>(window, [this, window] {
        useTransparentTitlebar(window);
        emit fullscreenExited();
    });
#endif
    updateState();
}

void WindowState::restoreAndShow()
{
    if (!m_window)
        return;
    QScreen *screen = m_window->screen() ? m_window->screen() : qGuiApp->primaryScreen();
    int width = m_width;
    int height = m_height;
    if (screen) {
        const QRect available = screen->availableGeometry();
        if (available.width() > 0)
            width = qMin(width, available.width());
        if (available.height() > 0)
            height = qMin(height, available.height());
    }
    const int minWidth = m_window->minimumWidth();
    const int minHeight = m_window->minimumHeight();
    if (minWidth > 0)
        width = qMax(width, minWidth);
    if (minHeight > 0)
        height = qMax(height, minHeight);

    m_restoring = true;
    m_window->resize(width, height);
#ifdef Q_OS_WIN
    // Apply native snap/maximize styles before showing a frameless window maximized.
    if (!m_systemTitleBar) {
        m_window->create();
        m_snap.setActive(true);
    }
#endif
    if (m_maximized)
        m_window->showMaximized();
    else
        m_window->showNormal();
    m_restoring = false;
}

WindowState::~WindowState()
{
    if (m_saveTimer.isActive())
        flushSave();
}

bool WindowState::reportsFullscreenExit() const
{
#ifdef Q_OS_MACOS
    return true;
#else
    return false;
#endif
}

int WindowState::availableWidth() const
{
    return m_screen ? qMax(1, m_screen->availableGeometry().width() - 32) : kDefaultWidth;
}

int WindowState::availableHeight() const
{
    return m_screen ? qMax(1, m_screen->availableGeometry().height() - 48) : kDefaultHeight;
}

void WindowState::watchScreen(QScreen *screen)
{
    if (screen == m_screen)
        return;
    disconnect(m_screenGeometryConnection);
    m_screen = screen;
    if (screen)
        m_screenGeometryConnection = connect(screen, &QScreen::availableGeometryChanged,
                                            this, &WindowState::availableGeometryChanged);
    emit availableGeometryChanged();
}

void WindowState::onGeometryChanged()
{
    if (!m_enabled || !isNormalWindow(m_window) || m_restoring)
        return;
    m_saveTimer.start();
}

void WindowState::onVisibilityChanged()
{
    if (!m_enabled || !m_window || m_restoring)
        return;
    const QWindow::Visibility visibility = m_window->visibility();
    if (visibility == QWindow::Maximized) {
        m_maximized = true;
        m_saveTimer.start();
    } else if (isNormalWindow(m_window)) {
        m_maximized = false;
        m_saveTimer.start();
    } else if (visibility == QWindow::Hidden && !m_maximized && m_saveTimer.isActive()
               && m_window->windowStates() == Qt::WindowNoState
               && m_window->width() > 0 && m_window->height() > 0) {
        m_width = m_window->width();
        m_height = m_window->height();
    }
}

bool WindowState::eventFilter(QObject *watched, QEvent *event)
{
    // Platforms that report occlusion deliver it as an expose change.
    if (watched == m_window && event->type() == QEvent::Expose)
        updateState();
    return QObject::eventFilter(watched, event);
}

void WindowState::updateState()
{
    if (!m_window)
        return;
    const bool minimized = m_window->visibility() == QWindow::Minimized
        || m_window->visibility() == QWindow::Hidden;
    m_hidden = minimized || !m_window->isVisible() || !m_window->isExposed();
    setIdle(m_hidden || m_occlusion.occluded());

    if (qGuiApp->applicationState() == Qt::ApplicationActive) {
        m_unfocusedTimer.stop();
        setUnfocused(false);
    } else if (!m_unfocused && !m_unfocusedTimer.isActive()) {
        m_unfocusedTimer.start();
    }
    syncBackgroundIdle();
}

void WindowState::setIdle(bool value)
{
    if (value == m_idle)
        return;
    m_idle = value;
    emit idleChanged();
    syncBackgroundIdle();
}

void WindowState::setUnfocused(bool value)
{
    if (value == m_unfocused)
        return;
    m_unfocused = value;
    emit unfocusedChanged();
    syncBackgroundIdle();
}

void WindowState::syncBackgroundIdle()
{
    const bool fullscreen = m_window && m_window->visibility() == QWindow::FullScreen;
    m_inBackground = m_idle || (m_unfocused && !fullscreen);
    const bool value = m_idle || (m_inBackground && !m_keepBackgroundAnimating);
    if (value != m_backgroundIdle) {
        m_backgroundIdle = value;
        emit backgroundIdleChanged();
    }
    syncArtworkIdle();
}

void WindowState::setKeepBackgroundAnimating(bool value)
{
    if (value == m_keepBackgroundAnimating)
        return;
    m_keepBackgroundAnimating = value;
    syncBackgroundIdle();
}

void WindowState::setPauseArtworkInBackground(bool value)
{
    m_pauseArtworkInBackground = value;
    syncArtworkIdle();
}

void WindowState::syncArtworkIdle()
{
    const bool value = m_pauseArtworkInBackground ? m_inBackground : m_hidden;
    if (value == m_artworkIdle)
        return;
    m_artworkIdle = value;
    emit artworkIdleChanged();
}

void WindowState::save()
{
    if (!m_enabled)
        return;
    if (m_window) {
        const QWindow::Visibility visibility = m_window->visibility();
        if (visibility == QWindow::Maximized) {
            m_maximized = true;
        } else if (isNormalWindow(m_window)) {
            m_maximized = false;
            m_width = m_window->width();
            m_height = m_window->height();
        }
    }
    m_settings.setValue(QStringLiteral("window/maximized"), m_maximized);
    m_settings.setValue(QStringLiteral("window/width"), m_width);
    m_settings.setValue(QStringLiteral("window/height"), m_height);
}

void WindowState::flushSave()
{
    if (m_saveTimer.isActive()) {
        m_saveTimer.stop();
        save();
    }
    m_settings.sync();
}
