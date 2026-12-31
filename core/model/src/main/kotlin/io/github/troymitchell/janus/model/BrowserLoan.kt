// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.model

/**
 * The known watch for a browser on this phone. A watch has one connection, so the page that installs a new version finds
 * it only while the app lets go of it: docs/architecture.md, "A browser on this phone".
 *
 * While a browser has it, [WatchSnapshot.link] is [LinkState.WithBrowser]. That is never kept, and it is not what the
 * user has decided with [WatchCenter.keepConnected]. It ends with [takeBack], when the user wants something else of the
 * watch, by itself after a time, and with the process.
 */
interface BrowserLoan {
    /**
     * Let go of the watch. If a browser has it already, the time begins anew. Does nothing if there is nothing to let
     * go of: no watch is known, the user wants no connection anyway, or this app itself has lent it ([LinkState.Lent]).
     */
    fun lend()

    /** The user is back. The watch is looked for again at once. Does nothing if no browser has it. */
    fun takeBack()
}
