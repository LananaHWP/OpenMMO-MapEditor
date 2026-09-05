package de.lananahwp.openmmo.mapeditor.ui

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import de.lananahwp.openmmo.mapeditor.core.NdsTexture
import de.lananahwp.openmmo.mapeditor.core.NdsTri
import de.lananahwp.openmmo.mapeditor.eventstudio.*
import de.lananahwp.openmmo.mapeditor.model.NdsGrid
import java.awt.*
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.swing.*
import javax.swing.filechooser.FileNameExtensionFilter

/** Independent Studio sidecar with the editor's existing GBA and NDS map renderers. */
class EventStudioPanel : JPanel(BorderLayout(8, 8)) {
  var layer: EventStudioLayer? = null
    private set
  private var catalog: EventMapCatalog? = null
  private var address: EditorMapAddress? = null
  private var binding: EventMapBinding? = null
  private var selected: ObjectRow? = null
  private var displayedPlacements = emptyList<JsonObject>()
  private val bindingLabel = JLabel("Import a native event bundle and the server map catalog.")
  val bindingStatus: String get() = bindingLabel.text
  private val stateLabel = JLabel("Draft preview · Import a bundle to begin")
  private val objectModel = DefaultListModel<ObjectRow>()
  private val objects = JList(objectModel)
  private val inspector = JPanel()
  private val mapCards = JPanel(CardLayout())
  private val pretty = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create()
  private val canvas = MapCanvas({ _, _, _ -> }, { _, _ -> }, { _, _ -> },
      onMoveEvent = { marker, x, y -> displayedPlacements.getOrNull(marker.index)?.let { move(it, x, y) } },
      onSelectEvent = { marker, _ -> displayedPlacements.getOrNull(marker?.index ?: -1)?.let { selectObject("placements", it.text("id")) } })
  private val nds = NdsSoftwareMapView({ _, _ -> }, { _, _, _ -> }, { hit, dragging ->
    val x = hit.cellX; val y = hit.cellZ
    if (x != null && y != null) {
      if (dragging) selected?.takeIf { it.kind == "placements" }?.value?.let { move(it, x, y) }
      else displayedPlacements.lastOrNull { it.number("x") == x && it.number("y") == y }
          ?.let { selectObject("placements", it.text("id")) }
    }
    true // Studio never forwards a gesture to terrain/collision mutation.
  })

  init {
    border = BorderFactory.createEmptyBorder(8, 8, 8, 8)
    val top = JPanel(BorderLayout())
    val buttons = JPanel(FlowLayout(FlowLayout.LEFT))
    buttons.add(button("Import event bundle…", "importBundle", ::chooseImport))
    buttons.add(button("Import server map catalog…", "importCatalog", ::chooseCatalog))
    buttons.add(button("Export draft bundle…", "exportBundle", { chooseExport() }))
    buttons.add(stateLabel)
    top.add(buttons, BorderLayout.NORTH); top.add(bindingLabel, BorderLayout.SOUTH)
    add(top, BorderLayout.NORTH)
    canvas.showEventOverlay = true
    canvas.eventEditingEnabled = true
    nds.eventMarkersOnTop = true
    mapCards.add(JScrollPane(canvas), "gba")
    mapCards.add(nds, "nds")
    mapCards.add(JLabel("Open the matching map in the project tree to place Studio objects.", SwingConstants.CENTER), "empty")
    (mapCards.layout as CardLayout).show(mapCards, "empty")
    val right = JPanel(BorderLayout(4, 4))
    objects.visibleRowCount = 7
    objects.selectionMode = ListSelectionModel.SINGLE_SELECTION
    objects.addListSelectionListener { if (!it.valueIsAdjusting) { selected = objects.selectedValue; showInspector(); refreshMarkers() } }
    right.add(JScrollPane(objects), BorderLayout.NORTH)
    inspector.layout = BoxLayout(inspector, BoxLayout.Y_AXIS)
    right.add(JScrollPane(inspector), BorderLayout.CENTER)
    right.preferredSize = Dimension(340, 600)
    add(JSplitPane(JSplitPane.HORIZONTAL_SPLIT, mapCards, right).apply { resizeWeight = 1.0 }, BorderLayout.CENTER)
    add(JLabel("Studio event layer · Drag NPCs to move · Rotate/edit at right · Events remain drafts until published in native Studio"), BorderLayout.SOUTH)
  }

  fun menu(): JMenu = JMenu("Event Studio").apply {
    add(JMenuItem("Import Event Bundle…").apply { addActionListener { chooseImport() } })
    add(JMenuItem("Import Server Map Catalog…").apply { addActionListener { chooseCatalog() } })
    add(JMenuItem("Export Draft Bundle…").apply { addActionListener { chooseExport() } })
  }

  fun loadBundle(text: String) {
    val replacement = EventStudioLayer(EventBundleCodec.decode(text))
    replacement.onChanged = ::refresh
    layer = replacement
    selected = null
    refresh()
  }
  fun loadCatalog(text: String) { catalog = EventMapCatalog.decode(text); refresh() }
  fun showGbaMap(map: EditorMapAddress, image: BufferedImage) {
    address = map
    canvas.blockWidth = map.width; canvas.blockHeight = map.height; canvas.mapImage = image
    (mapCards.layout as CardLayout).show(mapCards, "gba")
    refresh()
  }
  fun showNdsMap(map: EditorMapAddress, grid: NdsGrid, triangles: List<NdsTri>, textures: Map<String, NdsTexture>, palettes: Map<String, IntArray>) {
    address = map
    nds.grid = grid; nds.modelTriangles = triangles; nds.modelTextures = textures; nds.modelPalettes = palettes
    (mapCards.layout as CardLayout).show(mapCards, "nds")
    refresh()
  }
  fun selectObject(kind: String, id: String) {
    objects.selectedIndex = (0 until objectModel.size()).firstOrNull { objectModel[it].kind == kind && objectModel[it].value.text("id") == id } ?: -1
  }
  fun confirmClose(): Boolean {
    if (layer?.dirty != true) return true
    return when (JOptionPane.showConfirmDialog(this, "Export your edited Studio draft before closing?", "Unsaved event bundle", JOptionPane.YES_NO_CANCEL_OPTION)) {
      JOptionPane.YES_OPTION -> chooseExport()
      JOptionPane.NO_OPTION -> true
      else -> false
    }
  }

  private fun refresh() {
    val root = layer?.bundle?.snapshot()
    binding = null
    bindingLabel.text = runCatching {
      val current = address ?: error("Open the matching map in the project tree.")
      val refs = root?.getAsJsonArray("maps") ?: error("Import a native event bundle.")
      val ref = refs.map { it.asJsonObject }.singleOrNull { it.number("regionId") == current.regionId && it.number("bankId") == current.bankId && it.number("mapId") == current.mapId }
          ?: error("This editor map has no unique reference in the event bundle.")
      binding = (catalog ?: error("Import the authoritative server map catalog to enable placement.")).bind(ref, current)
      "Bound: ${current.sourceKey} · ${current.regionId}/${current.bankId}/${current.mapId} · ${ref.text("catalogRevision")}" + if (binding!!.verified) "" else " · Unverified frame: draft preview only"
    }.getOrElse { it.message ?: "Map binding unavailable" }
    stateLabel.text = if (root == null) "Draft preview" else "Draft${if (layer!!.dirty) " *" else ""} · ${root.text("title")} · revision ${root.get("revision")}"
    val selection = selected?.let { it.kind to it.value.text("id") }
    objectModel.clear()
    root?.let {
      for (kind in listOf("placements", "areas", "storyNodes", "tradeOffers", "quests", "rewards", "objectives"))
        for (entry in it.getAsJsonArray(kind)) objectModel.addElement(ObjectRow(kind, entry.asJsonObject))
    }
    if (selection != null) selectObject(selection.first, selection.second)
    if (objects.selectedIndex < 0 && objectModel.size() > 0) objects.selectedIndex = 0
    showInspector(); refreshMarkers()
  }

  private fun refreshMarkers() {
    val root = layer?.bundle?.snapshot()
    val mapId = binding?.reference?.text("id")
    displayedPlacements = root?.getAsJsonArray("placements")?.map { it.asJsonObject }?.filter { it.text("mapRefId") == mapId }.orEmpty()
    // Renderer indices are ephemeral lookup positions. Bundle identity is always the UUID above.
    canvas.eventMarkers = displayedPlacements.mapIndexed { index, p -> MapEventMarker(p.number("x"), p.number("y"), MapEventType.PERSON, index) }
    canvas.selectedEventMarkers = canvas.eventMarkers.filter { displayedPlacements[it.index].text("id") == selected?.value?.text("id") }.toSet()
    nds.markers = displayedPlacements.map { p -> NdsEventMarker(p.number("x"), p.number("y"), p.text("name"), if (p.text("id") == selected?.value?.text("id")) Color(255, 210, 60, 240) else Color(60, 220, 150, 230)) }
    val areas = root?.getAsJsonArray("areas")?.map { it.asJsonObject }?.filter { it.text("mapRefId") == mapId }
        ?.map { Rectangle(it.number("x"), it.number("y"), it.number("width"), it.number("height")) }.orEmpty()
    canvas.eventAreas = areas; nds.eventAreas = areas
    canvas.repaint(); nds.repaint()
  }

  private fun showInspector() {
    inspector.removeAll()
    val row = selected
    if (row != null) {
      val obj = row.value
      inspector.add(JLabel(row.kind)); inspector.add(JLabel(obj.text("id")))
      when (row.kind) {
        "placements" -> {
          val x = field("Local x", "placementX", obj.get("x").asString)
          val y = field("Local y / NDS z", "placementY", obj.get("y").asString)
          val elevation = field("Elevation", "placementElevation", obj.get("elevation").asString)
          val sprite = field("Sprite region", "spriteRegion", obj.get("spriteRegion").asString)
          val graphic = field("Graphics ID", "graphicsId", obj.get("graphicsId").asString)
          inspector.add(JLabel("Facing: ${obj.text("facing")} · Sprite ${obj.get("spriteRegion")}/${obj.get("graphicsId")}"))
          inspector.add(button("Apply placement", "applyPlacement") {
            requireBound(obj)
            layer!!.editPlacement(obj.text("id"), x.text.toInt(), y.text.toInt(), elevation.text.toInt(), sprite.text.toInt(), graphic.text.toInt())
          })
          inspector.add(button("Rotate clockwise", "rotatePlacement") { layer!!.rotatePlacement(obj.text("id")) })
          inspector.add(button("Delete NPC", "deletePlacement") { layer!!.deletePlacement(obj.text("id")) })
        }
        "storyNodes" -> {
          val editable = obj.text("kind") in EventBundleCodec.editableNodeKinds
          inspector.add(JLabel("${obj.text("kind")}${if (editable) "" else " · Preserved read-only"}"))
          val text = area("Authored text", "storyText", obj.get("text")?.asString ?: "")
          text.isEditable = editable
          inspector.add(button("Apply text", "applyText") { layer!!.setText(obj.text("id"), text.text) }.apply { isEnabled = editable })
          area("Node references (read-only)", "nodeReferences", pretty.toJson(obj)).isEditable = false
        }
        "areas" -> {
          val x = field("Local x", "areaX", obj.get("x").asString)
          val y = field("Local y", "areaY", obj.get("y").asString)
          val width = field("Width", "areaWidth", obj.get("width").asString)
          val height = field("Height", "areaHeight", obj.get("height").asString)
          val method = field("Encounter method", "areaMethod", obj.text("method"))
          val entries = area("Encounter entries (species, levels, weight)", "areaEntries", pretty.toJson(obj.get("entries")))
          inspector.add(button("Apply area", "applyArea") {
            requireBound(obj)
            layer!!.editArea(obj.text("id"), x.text.toInt(), y.text.toInt(), width.text.toInt(), height.text.toInt(), method.text, entries.text)
          })
        }
        "tradeOffers" -> {
          val required = area("Required Pokémon", "offerRequired", pretty.toJson(obj.get("requiredPokemon")))
          val offered = area("Offered Pokémon", "offerGranted", pretty.toJson(obj.get("offeredPokemon")))
          val stock = field("Total stock (blank = unlimited)", "offerStock", obj.get("totalStock")?.takeUnless { it.isJsonNull }?.asString ?: "")
          inspector.add(JLabel("One exchange per account"))
          inspector.add(button("Apply offer", "applyOffer") { layer!!.editOffer(obj.text("id"), required.text, offered.text, stock.text.takeIf { it.isNotBlank() }?.toInt()) })
        }
        else -> area("Preserved content (edit structure in native Studio)", "preservedContent", pretty.toJson(obj)).isEditable = false
      }
    }
    layer?.let {
      inspector.add(Box.createVerticalStrut(12))
      val schedule = it.bundle.snapshot().getAsJsonObject("schedule")
      inspector.add(JLabel("Schedule: ${schedule.text("kind")}"))
      val seconds = field("Duration from first publication (seconds)", "durationSeconds", schedule.get("durationSeconds")?.takeUnless { v -> v.isJsonNull }?.asString ?: "86400")
      inspector.add(button("Apply duration", "applyDuration") { it.setDuration(seconds.text.toLong()) })
      inspector.add(button("24-hour preset", "duration24h") { it.setDuration(86400) })
    }
    inspector.revalidate(); inspector.repaint()
  }

  private fun requireBound(obj: JsonObject) { require(binding?.reference?.text("id") == obj.text("mapRefId")) { "Open and bind this object's authoritative map before editing its position" } }
  private fun move(obj: JsonObject, x: Int, y: Int) = report {
    requireBound(obj)
    layer!!.movePlacement(obj.text("id"), x, y, obj.number("elevation"))
  }
  private fun field(label: String, id: String, text: String): JTextField = JTextField(text).also {
    inspector.add(JLabel(label)); it.name = id; it.maximumSize = Dimension(Int.MAX_VALUE, 28); inspector.add(it)
  }
  private fun area(label: String, id: String, text: String): JTextArea = JTextArea(text, 5, 25).also {
    inspector.add(JLabel(label)); it.name = id; it.lineWrap = true; it.wrapStyleWord = true
    inspector.add(JScrollPane(it).apply { preferredSize = Dimension(300, 110); maximumSize = Dimension(Int.MAX_VALUE, 150) })
  }
  private fun button(label: String, id: String, action: () -> Unit): JButton = JButton(label).apply { name = id; addActionListener { report(action) } }
  private fun report(action: () -> Unit) { try { action() } catch (e: Exception) { JOptionPane.showMessageDialog(this, e.message ?: "Invalid event data", "Event Studio", JOptionPane.ERROR_MESSAGE) } }
  private fun chooser(title: String) = JFileChooser().apply { dialogTitle = title; fileFilter = FileNameExtensionFilter("Event Studio JSON", "json") }
  private fun chooseImport() = report {
    if (!confirmClose()) return@report
    val picker = chooser("Import Event Studio bundle (draft)")
    if (picker.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) loadBundle(EventBundleCodec.readBounded(picker.selectedFile))
  }
  private fun chooseCatalog() = report {
    val picker = chooser("Import authoritative server map catalog")
    if (picker.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) loadCatalog(EventBundleCodec.readBounded(picker.selectedFile))
  }
  private fun chooseExport(): Boolean {
    val current = layer ?: return false
    val picker = chooser("Export Event Studio draft bundle")
    if (picker.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return false
    val file = picker.selectedFile
    if (file.exists() && JOptionPane.showConfirmDialog(this, "Replace ${file.name}?", "Export draft", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return false
    return try {
      val temporary = Files.createTempFile(file.absoluteFile.parentFile.toPath(), ".event-studio-", ".json")
      try {
        Files.writeString(temporary, EventBundleCodec.encode(current.bundle), Charsets.UTF_8)
        Files.move(temporary, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
      } finally { Files.deleteIfExists(temporary) }
      current.markSaved(); true
    } catch (e: Exception) { JOptionPane.showMessageDialog(this, e.message, "Export failed", JOptionPane.ERROR_MESSAGE); false }
  }
  private data class ObjectRow(val kind: String, val value: JsonObject) {
    override fun toString() = "$kind · ${value.get("name")?.asString ?: value.get("title")?.asString ?: value.get("kind")?.asString ?: value.text("id").takeLast(8)}"
  }
}
