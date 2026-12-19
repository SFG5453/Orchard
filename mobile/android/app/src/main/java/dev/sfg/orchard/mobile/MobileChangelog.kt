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
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU Affero General Public License for more
 * details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Orchard. If not, see <https://www.gnu.org/licenses/>.
 */

package dev.sfg.orchard.mobile

import dev.sfg.orchard.connect.BuildConfig

const val DISCORD_INVITE_URL = "https://discord.com/invite/bBSrkYu4yV"

/** Announcement shown above a release's notes. */
data class ReleaseCallout(val title: String, val text: String, val action: String, val url: String)

/** Bundled changelog and current release notes for Orchard Mobile. */
object MobileChangelog {
    const val CURRENT_VERSION = BuildConfig.VERSION_NAME
    const val CURRENT_CODENAME = BuildConfig.CODENAME

    val CURRENT_CALLOUT: ReleaseCallout? = ReleaseCallout(
        title = "Follow Orchard on Discord",
        text = "Join the Orchard Discord for all future updates, including release announcements and links to new downloads.",
        action = "Join Discord",
        url = DISCORD_INVITE_URL,
    )

    val CURRENT_RELEASE_NOTES =
        """
        ### Final update for this version of Orchard

        - **Future updates**: Join the Orchard Discord at https://discord.com/invite/bBSrkYu4yV or from Settings, About.
        - **Orchard Mobile v2**: The app is being rewritten for Android and iOS on a new codebase with Adaptive Mix v2, a new updater, and performance optimizations.
        """
            .trimIndent()
}
