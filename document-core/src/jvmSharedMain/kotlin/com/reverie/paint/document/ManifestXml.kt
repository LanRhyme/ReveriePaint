// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import org.w3c.dom.Element
import org.w3c.dom.Node

/** Platform XML readers must disable external resources and DTDs before returning an element. */
interface ManifestXml {
    fun read(bytes: ByteArray, root: String): Element
    fun write(name: String, content: Element.() -> Unit): ByteArray
}

internal fun Element.child(tag: String, build: Element.() -> Unit) {
    appendChild(ownerDocument.createElement(tag).apply(build))
}

internal fun checkXmlText(name: String) {
    // Do not let an XML-incompatible layer name produce a project that cannot be reopened.
    var offset = 0
    while (offset < name.length) {
        val c = Character.codePointAt(name, offset)
        valid(c == 9 || c == 10 || c == 13 || c in 32..0xd7ff || c in 0xe000..0xfffd || c in 0x10000..0x10ffff)
        offset += Character.charCount(c)
    }
}

internal fun Element.setLayerName(name: String) {
    checkXmlText(name)
    setAttribute("name", name)
}

internal fun Element.children(
    tag: String? = null, limit: Int = 1, vararg alternateTags: String,
): List<Element> = buildList {
    val nodes = childNodes
    for (i in 0 until nodes.length) {
        val node = nodes.item(i)
        when (node.nodeType) {
            Node.ELEMENT_NODE -> {
                supported(node.nodeName == tag || node.nodeName in alternateTags)
                if (size >= limit) fail(ProjectIssue.LIMIT)
                add(node as Element)
            }
            Node.TEXT_NODE -> valid(node.nodeValue.isBlank())
            Node.COMMENT_NODE -> Unit
            else -> fail(ProjectIssue.FEATURES)
        }
    }
}

internal fun Element.onlyAttributes(keys: Set<String>): Boolean =
    (0 until attributes.length).all { attributes.item(it).nodeName in keys }

internal fun Element.attr(name: String, default: String): String =
    if (hasAttribute(name)) getAttribute(name) else default

internal fun Element.int(name: String, default: Int? = null): Int {
    if (default != null && !hasAttribute(name)) return default
    return getAttribute(name).toIntOrNull() ?: fail(ProjectIssue.DAMAGED)
}

/** REVP and Krita spell the same index differently. Never silently prefer one contradictory label. */
internal fun Element.layerColorLabel(json: Int? = null): Int {
    var label = json
    fun add(value: String?) {
        if (value == null) return
        val next = value.toIntOrNull() ?: fail(ProjectIssue.DAMAGED)
        valid(label == null || label == next)
        label = next
    }
    add(getAttributeNode("color_label")?.value)
    add(getAttributeNode("colorlabel")?.value)
    add(getAttributeNodeNS(EXTENSION, "color-label")?.value)
    return label ?: 0
}
