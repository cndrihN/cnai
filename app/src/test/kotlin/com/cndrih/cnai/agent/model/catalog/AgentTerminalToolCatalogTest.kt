package com.cndrih.cnai.agent.model.catalog

import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTerminalToolCatalogTest {
    @Test
    fun ubuntuDocumentMediaSecurityAndReverseEngineeringToolsAreAdvertisedToModels() {
        val tools = AgentToolCatalog.build(terminalTools = true, browserTools = false)
        val description = (0 until tools.length())
            .map(tools::getJSONObject)
            .first { it.getJSONObject("function").getString("name") == "terminal" }
            .getJSONObject("function")
            .getString("description")

        listOf(
            "cn-pdf-export",
            "GIMP",
            "Krita",
            "Inkscape",
            "Audacity",
            "LibreOffice Writer",
            "LibreOffice Calc",
            "LibreOffice Impress",
            "mdbtools",
            "sqlmap",
            "Nikto",
            "Nuclei",
            "Wapiti",
            "Lynis",
            "OpenVAS",
            "radare2",
            "YARA",
            "JADX",
            "apktool",
            "gem install wpscan",
            "DISPLAY=:1",
            "full absolute path in inline code",
        ).forEach { capability ->
            assertTrue("Missing terminal capability instruction: $capability", description.contains(capability, ignoreCase = true))
        }
    }
}
