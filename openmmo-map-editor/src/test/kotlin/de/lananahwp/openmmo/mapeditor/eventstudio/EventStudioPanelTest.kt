package de.lananahwp.openmmo.mapeditor.eventstudio

import de.lananahwp.openmmo.mapeditor.ui.EventStudioPanel
import de.lananahwp.openmmo.mapeditor.model.NdsGrid
import java.awt.Component
import java.awt.Container
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.test.*

class EventStudioPanelTest {
  @Test fun `main editor window registers Studio menu and event layer tab`() {
    SwingUtilities.invokeAndWait {
      val frame = de.lananahwp.openmmo.mapeditor.ui.EditorFrame(emptyList())
      try {
        assertTrue((0 until frame.jMenuBar.menuCount).any { frame.jMenuBar.getMenu(it).text == "Event Studio" })
        fun panels(c: Container): List<EventStudioPanel> = c.components.flatMap { if (it is EventStudioPanel) listOf(it) else if (it is Container) panels(it) else emptyList() }
        assertEquals(1, panels(frame).size)
      } finally { frame.dispose() }
    }
  }

  @Test fun `real Swing layer renders native bundle on map and buttons edit portable content`() {
    SwingUtilities.invokeAndWait {
      val panel = EventStudioPanel()
      val fixture = javaClass.getResource("/eventstudio/researcher-v1.json")!!.readText()
      panel.loadBundle(fixture)
      val root = panel.layer!!.bundle.snapshot()
      panel.loadCatalog("{\"schemaVersion\":1,\"maps\":${root.get("maps")}}")
      val address = EditorMapAddress(3, 16, 0, "synthetic/outdoor", 32, 24)
      panel.showNdsMap(address, NdsGrid(32, 24), emptyList(), emptyMap(), emptyMap())
      assertTrue(panel.bindingStatus.contains("Bound"))
      panel.selectObject("placements", "00000000-0000-4000-8000-000000000104")
      (find(panel, "placementX") as JTextField).text = "14"
      (find(panel, "placementY") as JTextField).text = "16"
      (find(panel, "applyPlacement") as JButton).doClick()
      (find(panel, "rotatePlacement") as JButton).doClick()
      val npc = panel.layer!!.bundle.snapshot().getAsJsonArray("placements")[1].asJsonObject
      assertEquals(14, npc.get("x").asInt)
      assertEquals(16, npc.get("y").asInt)
      assertEquals("WEST", npc.get("facing").asString)
      val frame = JFrame("Studio synthetic map proof").apply { contentPane = panel; setSize(1200, 760); isVisible = true }
      try {
        val image = BufferedImage(1200, 760, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().also { panel.printAll(it); it.dispose() }
        val out = File("build/event-studio-proof/nds-studio.png").apply { parentFile.mkdirs() }
        ImageIO.write(image, "png", out)
        assertTrue(out.length() > 1000)
      } finally { frame.dispose() }
      panel.showGbaMap(address, BufferedImage(512, 384, BufferedImage.TYPE_INT_RGB))
      assertTrue(panel.bindingStatus.contains("Bound"))
      assertEquals(root.get("quests"), panel.layer!!.bundle.snapshot().get("quests"))
    }
  }

  private fun find(parent: Container, name: String): Component = parent.components.firstOrNull { it.name == name }
      ?: parent.components.filterIsInstance<Container>().firstNotNullOfOrNull { runCatching { find(it, name) }.getOrNull() }
      ?: error("Missing UI component $name")
}
