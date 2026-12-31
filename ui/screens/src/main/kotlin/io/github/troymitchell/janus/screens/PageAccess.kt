// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

/** The way to a page on the web. This app shows none itself, and loads nothing from one. */
interface PageAccess {
    /**
     * Open [page] in a browser. [bluetooth]: the page reaches the watch by itself, which on a phone few browsers can
     * do, so the one that can comes first. Returns whether a browser was there, and the page may still not load.
     */
    fun open(page: String, bluetooth: Boolean = false): Boolean

    /** Let the user send the address of [page] to another device, or copy it. */
    fun share(page: String)
}
