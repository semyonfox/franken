package ie.semyon.franken

import androidx.compose.runtime.snapshots.Snapshot

// a tab whose group has gone missing gets a container of its own rather than the normal cookies. not "group:<name>",
// which can belong to a group that was renamed since
internal fun Browser.contextFor(tab: Tab): String? {
    val name = tab.group
    if (tab.private || name == null) return null
    return store.groups.find { it.name == name }?.contextId ?: "missing:$name"
}

// a session can't change container, so moving a tab swaps it for a new one that loads the address again with the
// group's cookies. the back list stays behind, gecko keeps typed form text and post data in it
fun Browser.setGroup(tab: Tab, group: String?) {
    if (tab.group == group) return
    val before = contextFor(tab)
    tab.group = group
    store.save()
    if (contextFor(tab) == before) return
    val s = tab.session
    if (s != null) {
        runtime.webExtensionController.setTabActive(s, false)
        releaseSession(tab)
    }
    tab.liveState = null
    tab.savedState = null
    tab.history = emptyList()
    tab.historyIndex = 0
    tab.canBack = false
    tab.canForward = false
    if (s != null && tab === active) ensureSession(tab).setActive(true)
}

// open tabs plus the one undo would bring back
private fun Browser.tabsInGroup(name: String) = (store.tabs + listOfNotNull(undo?.tab)).filter { it.group == name }

// the container stays the same, so open pages and their logins carry on. false if the name is blank or taken
fun Browser.editGroup(group: Group, name: String, color: Long): Boolean {
    val new = name.trim()
    val at = store.groups.indexOfFirst { it.contextId == group.contextId }
    if (at < 0 || new.isEmpty()) return false
    val old = store.groups[at].name
    // tabs can carry the name of a group that's gone missing, and taking it would move them into this one
    val taken = tabsInGroup(new).isNotEmpty() ||
        store.groups.any { it.contextId != group.contextId && it.name.equals(new, ignoreCase = true) }
    if (new != old && taken) return false
    Snapshot.withMutableSnapshot {
        store.groups[at] = store.groups[at].copy(name = new, color = color)
        if (new != old) {
            tabsInGroup(old).forEach { it.group = new }
            store.closed.indices.filter { store.closed[it].group == old }.forEach { store.closed[it] = store.closed[it].copy(group = new) }
        }
    }
    store.save()
    return true
}

// its tabs stay open as ordinary tabs, signed out. the group's cookies and site data go for good, so ask first
fun Browser.deleteGroup(group: Group) {
    val gone = store.groups.find { it.contextId == group.contextId } ?: return
    // moving a tab out closes its session, and an open one could write data back after the clear
    tabsInGroup(gone.name).forEach { setGroup(it, null) }
    store.closed.indices.filter { store.closed[it].group == gone.name }
        .forEach { store.closed[it] = store.closed[it].copy(group = null, state = null) }
    store.groups.remove(gone)
    runtime.storageController.clearDataForSessionContext(gone.contextId)
    store.save()
}
