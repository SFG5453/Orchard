/*
 * Copyright (C) 2026 SFG545
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

#include "lyrics/lyrics_provider_settings.h"

#include <QSettings>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QTest>
#include <QVariantMap>

class LyricsProviderSettingsTest : public QObject {
  Q_OBJECT
  QTemporaryDir directory;

private slots:
  void initTestCase() {
    QVERIFY(directory.isValid());
    QCoreApplication::setOrganizationName(QStringLiteral("OrchardTests"));
    QCoreApplication::setApplicationName(QStringLiteral("LyricsProviderSettingsTest"));
    QSettings::setDefaultFormat(QSettings::IniFormat);
    QSettings::setPath(QSettings::IniFormat, QSettings::UserScope, directory.path());
  }

  void cleanup() { QSettings().clear(); }

  void defaultOrder() {
    LyricsProviderSettings settings;
    QCOMPARE(settings.enabledProviders(),
             (QStringList{"bini", "betterlyrics", "lyricsplus", "lrclib", "netease", "qqmusic", "youtube"}));
    QCOMPARE(settings.label(QStringLiteral("apple")), QStringLiteral("Apple Music"));
    QCOMPARE(settings.label(QStringLiteral("betterlyrics")), QStringLiteral("BetterLyrics"));
    QCOMPARE(settings.label(QStringLiteral("netease")), QStringLiteral("NetEase Music"));
    QCOMPARE(settings.label(QStringLiteral("qqmusic")), QStringLiteral("QQ Music"));
  }

  void appleMusicReplacesItsMirrorsWhileConnected() {
    QSettings().setValue(QStringLiteral("lyrics/providers"), QVariantList{
        QVariantMap{{"id", "lrclib"}, {"enabled", true}},
        QVariantMap{{"id", "bini"}, {"enabled", true}},
    });
    LyricsProviderSettings settings;
    QSignalSpy changed(&settings, &LyricsProviderSettings::changed);
    settings.setAppleMusicConnected(true);
    QCOMPARE(changed.count(), 1);
    QCOMPARE(settings.enabledProviders(), (QStringList{"apple", "lrclib", "netease", "qqmusic", "youtube"}));
    QCOMPARE(settings.label(QStringLiteral("apple")), QStringLiteral("Apple Music"));
    settings.moveProvider(0, 4);
    QCOMPARE(settings.enabledProviders(), (QStringList{"lrclib", "netease", "qqmusic", "youtube", "apple"}));
    settings.setAppleMusicConnected(false);
    QCOMPARE(settings.enabledProviders(),
             (QStringList{"lrclib", "bini", "betterlyrics", "lyricsplus", "netease", "qqmusic", "youtube"}));
  }

  void persistsOrderAndDisabledProviders() {
    {
      LyricsProviderSettings settings;
      settings.moveProvider(1, 0);
      settings.setEnabled(QStringLiteral("bini"), false);
      QSettings().sync();
    }
    LyricsProviderSettings loaded;
    QCOMPARE(loaded.providers().first().toMap().value(QStringLiteral("id")).toString(), QStringLiteral("betterlyrics"));
    QCOMPARE(loaded.enabledProviders(),
             (QStringList{"betterlyrics", "lyricsplus", "lrclib", "netease", "qqmusic", "youtube"}));
    QVERIFY(!loaded.providers().at(1).toMap().value(QStringLiteral("enabled")).toBool());
    for (const auto &id : loaded.enabledProviders()) loaded.setEnabled(id, false);
    LyricsProviderSettings disabled;
    QVERIFY(disabled.enabledProviders().isEmpty());
  }

  void repairsUnknownAndDuplicateProviders() {
    QSettings().setValue(QStringLiteral("lyrics/providers"), QVariantList{
        QVariantMap{{"id", "unknown"}},
        QVariantMap{{"id", "betterlyrics"}, {"enabled", false}},
        QVariantMap{{"id", "betterlyrics"}, {"enabled", true}},
    });
    LyricsProviderSettings settings;
    QCOMPARE(settings.providers().size(), 7);
    QCOMPARE(settings.providers().first().toMap().value(QStringLiteral("id")).toString(), QStringLiteral("betterlyrics"));
    QVERIFY(!settings.enabledProviders().contains(QStringLiteral("betterlyrics")));
    const auto original = settings.providers();
    settings.moveProvider(-1, 0);
    settings.moveProvider(0, 7);
    settings.setEnabled(QStringLiteral("unknown"), false);
    QCOMPARE(settings.providers(), original);
  }
};

QTEST_GUILESS_MAIN(LyricsProviderSettingsTest)
#include "lyrics_provider_settings_test.moc"
