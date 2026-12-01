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
#include "window_state.h"

#include <QApplication>
#include <QCoreApplication>
#include <QSettings>
#include <QTemporaryDir>
#include <QTest>
#include <QWindow>

class WindowStateTest : public QObject
{
    Q_OBJECT
    QTemporaryDir directory;

private slots:
    void initTestCase()
    {
        QVERIFY(directory.isValid());
        QCoreApplication::setOrganizationName(QStringLiteral("OrchardTests"));
        QCoreApplication::setApplicationName(QStringLiteral("WindowStateTest"));
        QSettings::setDefaultFormat(QSettings::IniFormat);
        QSettings::setPath(QSettings::IniFormat, QSettings::UserScope, directory.path());
    }

    void cleanup()
    {
        QSettings().clear();
        QSettings().sync();
    }

    void maximizedSurvivesHideToTrayAndRestart()
    {
        {
            QWindow window;
            WindowState state;
            state.setWindow(&window);
            window.resize(640, 480);
            window.showNormal();
            QCoreApplication::processEvents();

            window.resize(660, 490);
            QTest::qWait(500);

            window.showMaximized();
            QCoreApplication::processEvents();
            QCOMPARE(window.visibility(), QWindow::Maximized);

            // Hiding to the tray before or after the debounce interval keeps maximized intact.
            window.hide();
            QTest::qWait(500);
        }

        WindowState reopened;
        QVERIFY(reopened.initialMaximized());
        QCOMPARE(reopened.initialWidth(), 660);
        QCOMPARE(reopened.initialHeight(), 490);

        QWindow restored;
        reopened.setWindow(&restored);
        reopened.restoreAndShow();
        QCoreApplication::processEvents();
        QCOMPARE(restored.visibility(), QWindow::Maximized);
    }

    void maximizedSurvivesMinimizeAndFullscreen()
    {
        {
            QWindow window;
            WindowState state;
            state.setWindow(&window);
            window.resize(640, 480);
            window.showMaximized();
            QTest::qWait(500);

            window.showMinimized();
            QTest::qWait(500);

            window.showFullScreen();
            QTest::qWait(500);
        }

        WindowState reopened;
        QVERIFY(reopened.initialMaximized());
    }

    void pendingResizeFlushesBeforeHideAndExit()
    {
        {
            QWindow window;
            WindowState state;
            state.setWindow(&window);
            window.resize(620, 460);
            window.showNormal();
            QCoreApplication::processEvents();

            window.resize(680, 500);
            QCoreApplication::processEvents();
            window.hide();
            QCoreApplication::processEvents();
        }

        WindowState reopened;
        QVERIFY(!reopened.initialMaximized());
        QCOMPARE(reopened.initialWidth(), 680);
        QCOMPARE(reopened.initialHeight(), 500);

        QWindow restored;
        reopened.setWindow(&restored);
        reopened.restoreAndShow();
        QCoreApplication::processEvents();
        QCOMPARE(restored.visibility(), QWindow::Windowed);
        QCOMPARE(restored.width(), 680);
        QCOMPARE(restored.height(), 500);
    }

    void trayShowWindowPreservesMaximizedAndNormalState()
    {
        QWindow window;
        SystemTray tray(nullptr, nullptr);
        tray.setWindow(&window);

        window.resize(640, 480);
        window.showMaximized();
        QCoreApplication::processEvents();
        QCOMPARE(window.visibility(), QWindow::Maximized);

        window.hide();
        QCoreApplication::processEvents();
        tray.showWindow();
        QCoreApplication::processEvents();
        QVERIFY(window.isVisible());
        QCOMPARE(window.visibility(), QWindow::Maximized);

        window.showMinimized();
        QCoreApplication::processEvents();
        tray.showWindow();
        QCoreApplication::processEvents();
        QVERIFY(window.isVisible());
        QCOMPARE(window.visibility(), QWindow::Maximized);

        window.showNormal();
        window.resize(650, 470);
        QCoreApplication::processEvents();
        window.hide();
        QCoreApplication::processEvents();
        tray.showWindow();
        QCoreApplication::processEvents();
        QVERIFY(window.isVisible());
        QCOMPARE(window.visibility(), QWindow::Windowed);
        QCOMPARE(window.width(), 650);
        QCOMPARE(window.height(), 470);
    }
};

int main(int argc, char **argv)
{
    QApplication application(argc, argv);
    WindowStateTest test;
    return QTest::qExec(&test, argc, argv);
}
#include "window_state_test.moc"
