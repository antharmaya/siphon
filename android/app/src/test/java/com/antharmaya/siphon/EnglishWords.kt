package com.antharmaya.siphon

import com.antharmaya.siphon.model.Words
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Siphon's sentences for tests that run without Android: read from the same files, English unless said otherwise. */
class EnglishWords(folder: String = "values") : Words.Source {
    private val all: Map<String, Map<String, String>> = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$folder/strings.xml")).documentElement.let { root ->
        (0 until root.childNodes.length).map { root.childNodes.item(it) }.filterIsInstance<Element>().associate { e ->
            e.getAttribute("name") to if (e.tagName == "plurals") e.getElementsByTagName("item").let { l -> (0 until l.length).associate { i -> (l.item(i) as Element).let { it.getAttribute("quantity") to plain(it.textContent) } } } else mapOf("" to plain(e.textContent))
        }
    }

    private fun plain(s: String) = s.trim().removeSurrounding("\"").replace("\\n", "\n").replace("\\'", "'").replace("\\\"", "\"").replace("\\@", "@").replace("\\?", "?")

    override fun find(id: Int, many: Int?): String {
        val name = (if (many == null) R.string::class.java else R.plurals::class.java).fields.first { it.getInt(null) == id }.name
        val forms = all[name] ?: error("no words for $name")
        return if (many == null) forms.getValue("") else forms[if (many == 1) "one" else "other"] ?: forms.getValue("other")
    }
}
