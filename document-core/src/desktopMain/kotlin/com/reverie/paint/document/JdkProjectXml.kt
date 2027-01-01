// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.ByteArrayOutputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Element
import org.xml.sax.helpers.DefaultHandler

object JdkProjectXml : ManifestXml {
    override fun read(bytes: ByteArray, root: String): Element {
        val factory = DocumentBuilderFactory.newDefaultInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            // image, root stack, optional isolated groups, layer (or an empty group).
            val maxDepth = when (root) {
                "image" -> LayerNode.MAX_DEPTH + 3
                // DOC/IMAGE/layers, two elements per group, final layer. Allow one extra level
                // so the reader reports a depth limit rather than malformed XML at the boundary.
                "DOC" -> (LayerNode.MAX_DEPTH + 1) * 2 + 4
                // REVP root, isolated groups, paint layer and an optional transparency mask.
                "layers" -> LayerNode.MAX_DEPTH + 3
                // Inkscape emits svg/metadata/rdf:RDF/cc:Work/dc:format.
                "svg" -> 5
                else -> 4
            }
            setAttribute("jdk.xml.maxElementDepth", maxDepth.toString())
            setAttribute("jdk.xml.elementAttributeLimit", "64")
        }
        val parser = factory.newDocumentBuilder()
        parser.setErrorHandler(DefaultHandler())
        val element = parser.parse(bytes.inputStream()).documentElement
        valid(element.tagName == root)
        return element
    }

    override fun write(name: String, content: Element.() -> Unit): ByteArray {
        val doc = DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder().newDocument()
        doc.appendChild(doc.createElement(name).apply(content))
        val bytes = ByteArrayOutputStream()
        TransformerFactory.newDefaultInstance().newTransformer().transform(DOMSource(doc), StreamResult(bytes))
        return bytes.toByteArray()
    }
}
