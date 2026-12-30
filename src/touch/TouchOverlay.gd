class TouchOverlayLayer extends CanvasLayer:
	var hud: TouchOverlayControl
	var _perf_label: Label
	var _perf_timer := 0.0
	var _gpu_short := ""

	func _init():
		layer = 128
		process_mode = Node.PROCESS_MODE_ALWAYS
		if FileAccess.file_exists("user://localizations/active_extra.zip"):
			ProjectSettings.load_resource_pack("user://localizations/active_extra.zip", false)

	func _ready():
		hud = TouchOverlayControl.new()
		add_child(hud)
		_setup_port_runtime()

	func _setup_port_runtime():
		var adapter := ""
		var api_ver := ""
		if RenderingServer != null:
			adapter = str(RenderingServer.get_video_adapter_name()).strip_edges()
			api_ver = str(RenderingServer.get_video_adapter_api_version()).strip_edges()
		if not adapter.is_empty():
			var is_vk := RenderingServer.get_rendering_device() != null
			var api_str := ""
			if is_vk:
				api_str = ("Vulkan " + api_ver) if not api_ver.is_empty() else "Vulkan"
			else:
				var gl_parts := api_ver.split(" ")
				api_str = (gl_parts[0] + " " + gl_parts[1] + " " + gl_parts[2]) if gl_parts.size() >= 3 and gl_parts[0] == "OpenGL" else "OpenGL ES 3"
			var full_info := adapter + " (" + api_str + ")"
			var f := FileAccess.open("user://last_gpu_info.txt", FileAccess.WRITE)
			if f != null:
				f.store_string(full_info)
				f.close()
			_gpu_short = adapter
			if _gpu_short.length() > 28:
				_gpu_short = _gpu_short.substr(0, 28)
		var cfg := ConfigFile.new()
		if cfg.load("user://port_settings.cfg") != OK:
			return
		var cap := int(cfg.get_value("graphics", "max_fps", 0))
		if cap > 0:
			Engine.max_fps = cap
		if bool(cfg.get_value("hud", "show_perf_hud", false)):
			var box := PanelContainer.new()
			box.mouse_filter = Control.MOUSE_FILTER_IGNORE
			var sb := StyleBoxFlat.new()
			sb.bg_color = Color(0.05, 0.07, 0.11, 0.72)
			sb.set_corner_radius_all(6)
			sb.content_margin_left = 8
			sb.content_margin_right = 8
			sb.content_margin_top = 3
			sb.content_margin_bottom = 3
			box.add_theme_stylebox_override("panel", sb)
			box.set_anchors_preset(Control.PRESET_TOP_RIGHT)
			box.offset_left = -360
			box.offset_right = -78
			box.offset_top = 14
			box.offset_bottom = 42
			_perf_label = Label.new()
			_perf_label.mouse_filter = Control.MOUSE_FILTER_IGNORE
			_perf_label.horizontal_alignment = HORIZONTAL_ALIGNMENT_RIGHT
			_perf_label.add_theme_font_size_override("font_size", 13)
			_perf_label.add_theme_color_override("font_color", Color(0.85, 0.96, 0.88, 0.95))
			_perf_label.text = "-- FPS"
			box.add_child(_perf_label)
			add_child(box)

	func _process(delta):
		if _perf_label == null:
			return
		_perf_timer += delta
		if _perf_timer >= 0.5:
			_perf_timer = 0.0
			var fps := int(round(Engine.get_frames_per_second()))
			_perf_label.text = ("%d FPS • %s" % [fps, _gpu_short]) if not _gpu_short.is_empty() else ("%d FPS" % fps)

	func trigger_back_or_pause():
		if hud != null:
			hud.go_back()


class TouchOverlayControl extends Control:
	# Only our virtual events use this device. They never register a joypad.
	const CFG_PATH = "user://touch_controls.cfg"
	const REPEAT_DELAY = 0.32
	const REPEAT_INTERVAL = 0.06
	const INK = Color(0.91, 0.90, 0.87)
	const ACCENT = Color(0.80, 0.73, 0.58)
	const GROUP_NAMES = {"move": "Movement", "action": "Action", "extras": "Extra buttons", "cursor": "Scroll stick", "rhythm": "Rhythm pads"}

	var ui_visible := true
	var base_alpha := 0.48
	const DEFAULT_SPACING := 1.50
	const CROSS_RADIUS := 62.0
	const ROCKER_RADIUS := 54.0
	const CROSS_SIZE := Vector2(74, 74)
	const ROCKER_SIZE := Vector2(102, 80)
	var control_scale := 1.0
	var dpad_spacing := DEFAULT_SPACING
	var _spacing_preview: Control
	var left_handed := false
	var movement_style := 0 # Auto, stick, four directions, horizontal rocker.
	var layout_profile := 1 # 0 adaptive, 1 fixed gamepad, 2 rhythm.
	var show_next := false
	var positions := {}
	var context := "story"
	var vertical_movement := false
	var controller_connected := false
	var vp_size := Vector2(1280.0, 720.0)
	var safe_rect := Rect2(Vector2.ZERO, vp_size)
	var unit := 1.0
	var buttons := {}
	var finger_btn := {}
	var finger_kind := {}
	var btn_pressed_count := {}
	var _owned_move_dirs := {}
	var _action_owners := {}
	var _button_routes := {}
	# Keep ownership until UP even if a scene/layout changes under a held finger.
	var _consumed_fingers := {}
	var _swallow_mouse_release := false
	var lstick_finger := -1
	var lstick_origin := Vector2.ZERO
	var lstick_current := Vector2.ZERO
	var lstick_vec := Vector2.ZERO
	var _lstick_nav_dir := ""
	var rstick_finger := -1
	var rstick_origin := Vector2.ZERO
	var rstick_current := Vector2.ZERO
	var rstick_vec := Vector2.ZERO
	var _held_nav_dir := ""
	var _held_nav_timer := 0.0
	var _held_nav_repeating := false
	var _cursor_marker := Vector2(-1, -1)
	var _context_timer := 0.0
	var _prefs_timer := -1.0
	var _cache_dirty := true
	var _cached_scene: Node
	var _speech_nodes: Array = []
	var _thought_nodes: Array = []
	var _walkers: Array = []
	var _minigames: Array = []
	var _rhythm_nodes: Array = []
	var _typing_nodes: Array = []
	var _skip_nodes: Array = []
	var _menu_nodes: Array = []
	var _skip_action := ""
	var _source_info := {}
	var _primary_text := ""
	var _phone_stage := ""
	var _typing_target: Node
	var _panel: Control
	var _settings_scroll: ScrollContainer
	var _settings_was_paused := false
	var _settings_focus: Control
	var _modal_active := false
	var _editing := false
	var _editor_context := "explore"
	var _edit_before := {}
	var _edit_finger := -1
	var _edit_group := ""
	var _edit_offset := Vector2.ZERO

	func _init():
		mouse_filter = Control.MOUSE_FILTER_IGNORE
		process_mode = Node.PROCESS_MODE_ALWAYS

	func _ready():
		_load_prefs()
		get_viewport().size_changed.connect(_viewport_resized)
		Input.joy_connection_changed.connect(_on_joy_connection_changed)
		get_tree().node_added.connect(_on_node_added)
		get_tree().node_removed.connect(_on_node_removed)
		if Game.has_signal("will_change_scene"):
			Game.will_change_scene.connect(_on_scene_changing)
		_rescan()
		_refresh_controller()
		_refresh_context()

	func _ru() -> bool:
		var locale := TranslationServer.get_locale()
		return locale.begins_with("ru") or (locale.is_empty() and OS.get_locale_language() == "ru")

	func _t(en: String, ru: String) -> String:
		return ru if _ru() else en

	func _number(value, fallback: float, low: float, high: float) -> float:
		if not (value is int or value is float) or not is_finite(float(value)):
			return fallback
		return clampf(float(value), low, high)

	func _load_prefs():
		var cfg := ConfigFile.new()
		if cfg.load(CFG_PATH) != OK:
			return
		ui_visible = cfg.get_value("touch", "visible", true) == true
		var old_levels := [0.45, 0.70, 0.24]
		var old_idx := int(_number(cfg.get_value("touch", "opacity_idx", 0), 0, 0, 2))
		base_alpha = _number(cfg.get_value("touch", "opacity", old_levels[old_idx]), 0.48, 0.15, 0.90)
		control_scale = _number(cfg.get_value("touch", "scale", 1.0), 1.0, 0.75, 1.40)
		dpad_spacing = _number(cfg.get_value("touch", "dpad_spacing", DEFAULT_SPACING), DEFAULT_SPACING, 1.0, 2.0)
		left_handed = cfg.get_value("touch", "left_handed", false) == true
		movement_style = int(_number(cfg.get_value("touch", "movement", 0), 0, 0, 3))
		# Migrate the old explicit analog-stick preference without losing it.
		if not cfg.has_section_key("touch", "movement") and cfg.get_value("touch", "dpad_mode", true) == false:
			movement_style = 1
		layout_profile = int(_number(cfg.get_value("touch", "profile", 1), 1, 0, 2))
		show_next = cfg.get_value("touch", "show_next", false) == true
		var stored = cfg.get_value("touch", "positions", {})
		if stored is Dictionary:
			for key in stored:
				var point = stored[key]
				if key is String and key.length() < 64 and point is Vector2 and point.is_finite():
					positions[key] = point.clamp(Vector2.ZERO, Vector2.ONE)

	func _save_prefs():
		var cfg := ConfigFile.new()
		cfg.set_value("touch", "version", 5)
		cfg.set_value("touch", "visible", ui_visible)
		cfg.set_value("touch", "opacity", base_alpha)
		cfg.set_value("touch", "scale", control_scale)
		cfg.set_value("touch", "dpad_spacing", dpad_spacing)
		cfg.set_value("touch", "left_handed", left_handed)
		cfg.set_value("touch", "movement", movement_style)
		cfg.set_value("touch", "profile", layout_profile)
		cfg.set_value("touch", "show_next", show_next)
		cfg.set_value("touch", "positions", _edit_before if _editing else positions)
		# A killed game must not leave a half-written configuration.
		if cfg.save(CFG_PATH + ".tmp") == OK:
			DirAccess.rename_absolute(CFG_PATH + ".tmp", CFG_PATH)
		_prefs_timer = -1.0

	func _prefs_changed():
		_prefs_timer = 0.4
		if is_instance_valid(_spacing_preview):
			_spacing_preview.queue_redraw()
		_rebuild_layout()

	func _on_node_added(node: Node):
		if node == self or is_ancestor_of(node):
			return
		_track_node(node)

	func _on_node_removed(node: Node):
		_menu_nodes.erase(node)
		_skip_nodes.erase(node)
		if layout_profile != 0:
			return
		_speech_nodes.erase(node)
		_thought_nodes.erase(node)
		_minigames.erase(node)
		_rhythm_nodes.erase(node)
		_typing_nodes.erase(node)
		for walker in _walkers:
			if walker[0] == node:
				_walkers.erase(walker)
				break

	func _on_joy_connection_changed(_device: int, _connected: bool):
		# Release touches immediately, before the first physical-pad button.
		if _connected:
			_set_controller_connected(true)
		call_deferred("_refresh_controller")

	func _refresh_controller():
		_set_controller_connected(not Input.get_connected_joypads().is_empty())

	func _set_controller_connected(connected: bool):
		if connected == controller_connected:
			return
		_release_all_inputs()
		controller_connected = connected
		if connected and _modal_active:
			_close_settings()
		visible = not connected
		_rebuild_layout()

	func _process(delta: float):
		if _prefs_timer >= 0.0:
			_prefs_timer -= delta
			if _prefs_timer <= 0.0:
				_save_prefs()
		if _held_nav_dir != "":
			_held_nav_timer += delta
			if not _held_nav_repeating and _held_nav_timer >= REPEAT_DELAY:
				_held_nav_repeating = true
				_held_nav_timer = 0.0
				_pulse_nav_echo(_held_nav_dir)
			elif _held_nav_repeating and _held_nav_timer >= REPEAT_INTERVAL:
				_held_nav_timer = 0.0
				_pulse_nav_echo(_held_nav_dir)
		var marker: Vector2 = Utils.get_game_cursor_position() if Utils.touch_cursor_visible else Vector2(-1, -1)
		if marker != _cursor_marker:
			_cursor_marker = marker
			queue_redraw()
		_context_timer += delta
		if _context_timer >= 0.12:
			_context_timer = 0.0
			_refresh_controller()
			if not _modal_active and not controller_connected:
				_refresh_context()

	func _on_scene_changing():
		_release_all_inputs()
		Utils.reset_game_cursor()
		_cache_dirty = true

	func _node_visible(node: Node) -> bool:
		if not is_instance_valid(node) or not node.is_inside_tree() or node.is_queued_for_deletion():
			return false
		var parent = node
		while parent != null:
			if parent is CanvasItem and (not parent.visible or parent.modulate.a <= 0.0):
				return false
			if parent is CanvasLayer and not parent.visible:
				return false
			if parent is Node3D and not parent.visible:
				return false
			parent = parent.get_parent()
		return true

	func _focus_active(node: Node) -> bool:
		var focus = node.get("focus") if "focus" in node else node.get_node_or_null("Focus")
		return not is_instance_valid(focus) or ("active" in focus and focus.active)

	func _cache_nodes(node: Node):
		if node == self or node == get_parent():
			return
		_track_node(node)
		for child in node.get_children():
			_cache_nodes(child)

	func _track_node(node: Node):
		var script = node.get_script()
		if script is GDScript:
			var path: String = script.resource_path.to_lower()
			if path.ends_with("/ui/screens/game/mainmenu/mainmenu.gd"):
				_menu_nodes.append(node)
				return
			if path.ends_with("/scenes/_cutscenes/skiphint.gd") or path.ends_with("/components/animationplayer/skiphint.gd"):
				_skip_nodes.append(node)
				return
			if layout_profile != 0:
				return
			if path.ends_with("/speechbubble/speechbubble.gd"):
				_speech_nodes.append(node)
			elif path.ends_with("/thoughtbubble/thoughtbubble.gd"):
				_thought_nodes.append(node)
			elif path.ends_with("/chatscreen/choicetextfield.gd"):
				_typing_nodes.append(node)
			elif path.ends_with("/rhythmservice.gd") or path.ends_with("/karaoke/inputhandler.gd"):
				_rhythm_nodes.append(node)
			elif ("minigame" in path.get_file() and not "controller" in path) or path.ends_with("/binoculars.gd") or path.ends_with("/ch1sc1c/tvmscreen.gd"):
				_minigames.append(node)
			if not _source_info.has(path):
				var source: String = script.source_code
				_source_info[path] = ["move_left" in source and "move_right" in source and "focus.active" in source and "Input." in source, "move_up" in source and "move_down" in source]
			var info: Array = _source_info[path]
			if info[0] and not "minigame" in path:
				_walkers.append([node, info[1]])

	func _rescan():
		_speech_nodes.clear()
		_thought_nodes.clear()
		_walkers.clear()
		_minigames.clear()
		_rhythm_nodes.clear()
		_typing_nodes.clear()
		_skip_nodes.clear()
		_menu_nodes.clear()
		_cached_scene = get_tree().current_scene
		_cache_nodes(get_tree().root)
		_cache_dirty = false

	func _dialogue_active() -> bool:
		for node in _speech_nodes:
			if not _node_visible(node):
				continue
			var state = node.get("_state")
			if is_instance_valid(state) and ("dlg_text" in state or "choices" in state or "chosen_idx" in state):
				return true
		for node in _thought_nodes:
			if not _node_visible(node) or not _focus_active(node):
				continue
			var state = node.get("_state")
			if is_instance_valid(state) and ("dlg_text" in state or ("into" in state and state.into)):
				return true
		return false

	func _rhythm_active() -> bool:
		for node in _rhythm_nodes:
			if not _node_visible(node):
				continue
			if node.has_method("get_rhythm_chart") and not is_instance_valid(node.get_rhythm_chart()):
				continue
			if node.has_method("is_playing") and node.is_playing():
				return true
			if not node.has_method("is_playing"):
				# Karaoke uses a different, key-event based chart implementation.
				return true
		return false

	func _minigame_active() -> bool:
		for node in _minigames:
			if not _node_visible(node) or not _focus_active(node):
				continue
			if "_game_started" in node and not node._game_started:
				continue
			if node is CanvasItem or node is Node3D or "_game_started" in node:
				return true
		return false

	func _phone_state() -> String:
		_typing_target = null
		if not Utils.is_phone_active:
			return ""
		var candidates := _typing_nodes
		var navigator = Service.of("ScreenNavigator")
		if is_instance_valid(navigator) and navigator.has_method("top"):
			var screen = navigator.top()
			var field = screen.get("choice_text_field") if is_instance_valid(screen) and "choice_text_field" in screen else null
			candidates = [field] if is_instance_valid(field) else []
		for node in candidates:
			if not _node_visible(node):
				continue
			var state = node.get("state")
			if not is_instance_valid(state):
				continue
			_typing_target = node
			if state.has_method("_has_keystroke") or state.has_method("_next"):
				return "typing"
			if "is_erasing" in state:
				return "erase"
			if "compose_mode" in state and "type_str" in state:
				return "send"
		return ""

	func _select_context(facts: Dictionary) -> String:
		# Manual layouts remain identical in menus, cutscenes and gameplay.
		if layout_profile == 1:
			return "full"
		if layout_profile == 2:
			return "rhythm"
		if facts.get("menu", false):
			return "menu"
		if facts.get("cutscene", false):
			return "cutscene"
		if facts.get("dialogue", false):
			return "dialogue"
		if facts.get("phone", false):
			return "phone"
		if facts.get("rhythm", false):
			return "rhythm"
		if facts.get("minigame", false):
			return "full"
		if facts.get("explore", false):
			return "explore"
		return "story"

	func _action_label() -> String:
		var handler = Service.of("InteractiveAreaHandler")
		if is_instance_valid(handler) and "_last_active" in handler:
			var target = handler._last_active
			if is_instance_valid(target):
				var text = target.get("text")
				if text is String and not text.is_empty():
					return tr(text)
				match int(target.get("preset")):
					2: return _t("Look", "Осмотреть")
					3: return _t("Talk", "Говорить")
					4, 5, 6, 7: return _t("Go", "Перейти")
		return _t("Interact", "Действие")

	func _menu_active() -> bool:
		for node in _menu_nodes:
			if _node_visible(node):
				return true
		return false

	func _active_skip_action() -> String:
		for node in _skip_nodes:
			if not _node_visible(node):
				continue
			if "enabled" in node and node.enabled:
				return "ui_cancel"
			if "active" in node and node.active:
				return "skip"
		return ""

	func _refresh_context():
		if layout_profile != 0:
			var next := "rhythm" if layout_profile == 2 else "full"
			var scene = get_tree().current_scene
			if scene != _cached_scene:
				_release_all_inputs()
				_cached_scene = scene
			var stage := _phone_state()
			if stage != _phone_stage:
				# A held Type press must stop before Send becomes available, but a
				# change in chat state must not release movement or rebuild ABXY.
				for id in _button_routes.keys():
					if _button_routes[id].typing:
						btn_pressed_count[id] = 1
						_release_button(id)
						for finger in finger_btn:
							if finger_btn[finger] == id:
								finger_btn[finger] = ""
								finger_kind.erase(finger)
				_phone_stage = stage
			if context != next or (buttons.is_empty() and not controller_connected):
				context = next
				_rebuild_layout()
			return
		if _cached_scene != get_tree().current_scene:
			_release_all_inputs()
			_cache_dirty = true
		if _cache_dirty:
			_rescan()
		var scene = get_tree().current_scene
		var path: String = scene.scene_file_path if is_instance_valid(scene) else ""
		var handler = Service.of("InteractiveAreaHandler")
		var explore: bool = is_instance_valid(handler) and handler.get("enabled") == true
		var vertical := false
		for entry in _walkers:
			if _node_visible(entry[0]) and _focus_active(entry[0]):
				explore = true
				vertical = vertical or entry[1]
		var stage := _phone_state()
		var skip_action := _active_skip_action()
		var navigator = Service.of("ScreenNavigator")
		var phone_focused: bool = Utils.is_phone_active and is_instance_valid(navigator) and _focus_active(navigator)
		var next_context := _select_context({
			"menu": Game.paused or path.begins_with("res://ui/screens/Game/") or _menu_active(),
			"cutscene": not skip_action.is_empty(),
			"dialogue": _dialogue_active() and not FocusManager.is_focus_universal() and not phone_focused, "phone": Utils.is_phone_active,
			"rhythm": _rhythm_active(), "minigame": _minigame_active(),
			"explore": explore and FocusManager.is_focus_universal()
		})
		var label := _action_label()
		var changed := next_context != context or buttons.is_empty()
		changed = changed or (next_context == "explore" and vertical != vertical_movement)
		changed = changed or (next_context == "phone" and stage != _phone_stage)
		changed = changed or (next_context == "cutscene" and skip_action != _skip_action)
		context = next_context
		vertical_movement = vertical
		_phone_stage = stage
		_skip_action = skip_action
		_primary_text = label
		if changed:
			_rebuild_layout()
		elif context == "phone" and buttons.has("phone_direct") and is_instance_valid(_typing_target):
			var field: Rect2 = _typing_target.get_global_rect()
			buttons.phone_direct.center = field.get_center()
			buttons.phone_direct.size = field.size
		elif buttons.has("primary") and context == "explore" and buttons.primary.label != label:
			buttons.primary.label = label
			_cache_button_drawing(buttons.primary)
			queue_redraw()

	func _layout_context() -> String:
		return _editor_context if _editing else context

	func _is_rhythm_active() -> bool:
		return _layout_context() == "rhythm"

	func _stick_enabled() -> bool:
		return (ui_visible or _editing) and _layout_context() in ["explore", "full"] and movement_style == 1

	func _cursor_enabled() -> bool:
		return (ui_visible or _editing) and _layout_context() == "full"

	func _update_metrics():
		var viewport_size := get_viewport_rect().size
		if viewport_size.x > 100.0 and viewport_size.y > 100.0:
			vp_size = viewport_size
		size = vp_size
		unit = vp_size.y / 720.0
		safe_rect = Rect2(Vector2.ZERO, vp_size)
		var physical := DisplayServer.get_display_safe_area()
		if physical.size.x > 0 and physical.size.y > 0:
			var transformed: Rect2 = get_viewport().get_screen_transform().affine_inverse() * Rect2(physical)
			var clipped := safe_rect.intersection(transformed)
			if clipped.size.x > vp_size.x * 0.5 and clipped.size.y > vp_size.y * 0.5:
				safe_rect = clipped
		safe_rect = safe_rect.grow(-16.0 * unit)
		if is_instance_valid(_panel):
			_panel.position = Vector2.ZERO
			_panel.size = vp_size
		if is_instance_valid(_settings_scroll):
			_settings_scroll.custom_minimum_size = Vector2(minf(680.0 * unit, safe_rect.size.x - 56.0 * unit), safe_rect.size.y - 100.0 * unit)

	func _group_center(group: String, fallback: Vector2, extent: Vector2) -> Vector2:
		var key := _layout_context() + "/" + group
		var point: Vector2 = positions.get(key, fallback)
		if left_handed:
			point.x = 1.0 - point.x
		var center := safe_rect.position + point * safe_rect.size
		var low := safe_rect.position + extent
		var high := safe_rect.end - extent
		return _clamp_center(center, low, high)

	func _clamp_center(center: Vector2, low: Vector2, high: Vector2) -> Vector2:
		# Vector2.min/max are unavailable in the shipped Godot 4.1.4 runtime.
		return Vector2(clampf(center.x, minf(low.x, high.x), maxf(low.x, high.x)), clampf(center.y, minf(low.y, high.y), maxf(low.y, high.y)))

	func _uses_rocker() -> bool:
		return _layout_context() == "explore" and (movement_style == 3 or (movement_style == 0 and not vertical_movement))

	func _dpad_radius(rocker: bool) -> float:
		var s := unit * control_scale
		var radius := (ROCKER_RADIUS if rocker else CROSS_RADIUS) * dpad_spacing * s
		var limit := safe_rect.size.x * 0.5 - ROCKER_SIZE.x * s * 0.5 if rocker else minf(safe_rect.size.x, safe_rect.size.y) * 0.5 - CROSS_SIZE.x * s * 0.5
		return clampf(radius, 0.0, maxf(0.0, limit))

	func _get_lstick_home() -> Vector2:
		var s := unit * control_scale
		var extent := Vector2.ONE * 104.0 * s
		if not _stick_enabled():
			var rocker := _uses_rocker()
			var radius := _dpad_radius(rocker)
			extent = Vector2(radius, 0) + ROCKER_SIZE * s * 0.5 if rocker else Vector2.ONE * radius + CROSS_SIZE * s * 0.5
		return _group_center("move", Vector2(0.12, 0.78), extent)

	func _get_rstick_home() -> Vector2:
		return _group_center("cursor", Vector2(0.72, 0.85), Vector2.ONE * 60.0 * unit * control_scale)

	func _add_button(id: String, group: String, center: Vector2, dimensions: Vector2, label: String = "", joy: int = -1, action: String = "", arrow: String = "", kind: String = "game"):
		buttons[id] = {"id": id, "group": group, "center": center, "size": dimensions, "label": label, "joy_btn": joy, "extra_action": action, "arrow": arrow, "kind": kind, "draw": true}
		_cache_button_drawing(buttons[id])

	func _cache_button_drawing(button: Dictionary):
		var color := ACCENT if button.id in ["primary", "btn_a"] else INK
		var alpha := maxf(base_alpha, 0.45) if button.kind == "utility" else base_alpha
		for pressed in [false, true]:
			var opacity := minf(alpha + 0.24, 1.0) if pressed else alpha
			var style := StyleBoxFlat.new()
			style.bg_color = Color(0.07,0.08,0.10,opacity * (0.9 if pressed else 0.6))
			style.border_color = Color(color, opacity * (0.9 if pressed else 0.65))
			style.set_border_width_all(maxi(1, roundi(unit)))
			var radius: float = minf(button.size.x, button.size.y) * 0.5 if button.id in ["btn_a", "btn_b", "btn_x", "btn_y"] else minf(button.size.y * 0.5, 22.0 * unit * control_scale)
			style.set_corner_radius_all(roundi(radius))
			button["pressed_style" if pressed else "normal_style"] = style
		var font := ThemeDB.fallback_font
		var font_size := roundi((19 if button.size.y < 90 * unit * control_scale else 22) * unit * control_scale)
		var text: String = button.label
		if font != null and not text.is_empty():
			while font.get_string_size(text, HORIZONTAL_ALIGNMENT_LEFT, -1, font_size).x > button.size.x - 26 * unit * control_scale and text.length() > 2:
				text = text.left(text.length() - 2).strip_edges() + "…"
			var width := font.get_string_size(text, HORIZONTAL_ALIGNMENT_LEFT, -1, font_size).x
			button.text_offset = Vector2(-width * 0.5, (font.get_ascent(font_size) - font.get_descent(font_size)) * 0.5)
		else:
			button.text_offset = Vector2.ZERO
		button.draw_font = font
		button.draw_font_size = font_size
		button.draw_text = text

	func _rebuild_layout():
		_release_all_inputs()
		buttons.clear()
		_update_metrics()
		if controller_connected:
			queue_redraw()
			return
		var u := unit
		var s := u * control_scale
		var top := safe_rect.position.y + 32.0 * u
		if _editing:
			_add_button("edit_cancel", "", Vector2(vp_size.x * 0.5 - 190 * u, top), Vector2(140, 56) * u, _t("Cancel", "Отмена"), -1, "", "", "utility")
			_add_button("edit_reset", "", Vector2(vp_size.x * 0.5, top), Vector2(200, 56) * u, _t("Reset positions", "Сброс позиций"), -1, "", "", "utility")
			_add_button("edit_done", "", Vector2(vp_size.x * 0.5 + 190 * u, top), Vector2(140, 56) * u, _t("Done", "Готово"), -1, "", "", "utility")
		else:
			_add_button("settings", "", Vector2(safe_rect.position.x + 32 * u, top), Vector2(60, 60) * u, "", -1, "", "settings", "utility")
			if context == "cutscene":
				# Available from the first intro frame, including with gameplay controls hidden.
				var skip_joy := JOY_BUTTON_B if _skip_action == "ui_cancel" else -1
				_add_button("cutscene_skip", "", Vector2(safe_rect.end.x - 96 * u, top), Vector2(184, 60) * u, _t("Skip intro", "Пропустить"), skip_joy, "skip" if _skip_action == "skip" else "")
			else:
				_add_button("pause", "", Vector2(safe_rect.end.x - 32 * u, top), Vector2(60, 60) * u, "", JOY_BUTTON_START, "", "pause")
		if not ui_visible and not _editing:
			queue_redraw()
			return
		var mode := _layout_context()
		if mode == "rhythm":
			var lane_w := minf(210.0 * s, (safe_rect.size.x - 48.0 * u) / 4.0 - 12.0 * u)
			var row_size := Vector2((lane_w + 12.0 * u) * 4.0 - 12.0 * u, 112.0 * s)
			var center := _group_center("rhythm", Vector2(0.5, 0.86), row_size * 0.5)
			var arrows := ["left", "down", "up", "right"]
			var joys := [JOY_BUTTON_LEFT_SHOULDER, JOY_BUTTON_DPAD_DOWN, JOY_BUTTON_Y, JOY_BUTTON_RIGHT_SHOULDER]
			for i in range(4):
				_add_button("r_" + arrows[i], "rhythm", center + Vector2((i - 1.5) * (lane_w + 12.0 * u), 0), Vector2(lane_w, row_size.y), "", joys[i], "", arrows[i], "rhythm")
		elif mode in ["explore", "full"]:
			if not _stick_enabled():
				var home := _get_lstick_home()
				var rocker := _uses_rocker()
				var radius := _dpad_radius(rocker)
				if rocker:
					_add_button("d_left", "move", home + Vector2.LEFT * radius, ROCKER_SIZE * s, "", JOY_BUTTON_DPAD_LEFT, "move_left", "left", "move")
					_add_button("d_right", "move", home + Vector2.RIGHT * radius, ROCKER_SIZE * s, "", JOY_BUTTON_DPAD_RIGHT, "move_right", "right", "move")
				else:
					var dirs := ["up", "down", "left", "right"]
					var offsets := [Vector2.UP, Vector2.DOWN, Vector2.LEFT, Vector2.RIGHT]
					var joys := [JOY_BUTTON_DPAD_UP, JOY_BUTTON_DPAD_DOWN, JOY_BUTTON_DPAD_LEFT, JOY_BUTTON_DPAD_RIGHT]
					for i in range(4):
						_add_button("d_" + dirs[i], "move", home + offsets[i] * radius, CROSS_SIZE * s, "", joys[i], "move_" + dirs[i], dirs[i], "move")
			if mode == "explore":
				var center := _group_center("action", Vector2(0.88, 0.81), Vector2(130, 48) * s)
				_add_button("primary", "action", center, Vector2(250, 88) * s, _primary_text if not _primary_text.is_empty() else _t("Interact", "Действие"), -1, "interact")
			else:
				var center := _group_center("action", Vector2(0.88, 0.76), Vector2(148, 148) * s)
				var letters := ["A", "B", "X", "Y"]
				var offsets := [Vector2(0,84), Vector2(84,0), Vector2(-84,0), Vector2(0,-84)]
				var joys := [JOY_BUTTON_A, JOY_BUTTON_B, JOY_BUTTON_X, JOY_BUTTON_Y]
				for i in range(4):
					_add_button("btn_" + letters[i].to_lower(), "action", center + offsets[i] * s, Vector2(76,76) * s, letters[i], joys[i])
				var extra := _group_center("extras", Vector2(0.86, 0.43), Vector2(140, 36) * s)
				_add_button("btn_lb", "extras", extra + Vector2(-98,0) * s, Vector2(84,62) * s, "LB", JOY_BUTTON_LEFT_SHOULDER)
				_add_button("btn_skip", "extras", extra, Vector2(96,62) * s, "SKIP", -2, "skip_text")
				_add_button("btn_rb", "extras", extra + Vector2(98,0) * s, Vector2(84,62) * s, "RB", JOY_BUTTON_RIGHT_SHOULDER)
		elif mode == "phone":
			if _phone_stage != "" or _editing:
				var center := _group_center("action", Vector2(0.88, 0.82), Vector2(130, 48) * s)
				var typing := _phone_stage == "typing" or _editing
				var label := _t("Hold to type", "Печатать") if typing else _t("Send", "Отправить")
				if _phone_stage == "erase":
					label = _t("Erase", "Стереть")
				_add_button("primary", "action", center, Vector2(250,88) * s, label, -1, "k_interact" if typing else "ui_accept", "", "typing" if typing else "game")
				if typing and is_instance_valid(_typing_target) and not _editing:
					var rect: Rect2 = _typing_target.get_global_rect()
					_add_button("phone_direct", "", rect.get_center(), rect.size, "", -1, "k_interact", "", "typing")
					buttons.phone_direct.draw = false
		elif mode == "story" or (mode == "dialogue" and show_next):
			var center := _group_center("action", Vector2(0.90, 0.85), Vector2(85, 44) * s)
			_add_button("primary", "action", center, Vector2(160,76) * s, _t("Next", "Далее"), -1, "ui_accept")
		if mode in ["phone", "rhythm", "menu"]:
			var center := _group_center("extras", Vector2(0.92, 0.60), Vector2(66, 34) * s)
			_add_button("back", "extras", center, Vector2(122,62) * s, _t("Back", "Назад"), JOY_BUTTON_B)
		queue_redraw()

	func _hit_button(pos: Vector2) -> String:
		var best := ""
		var distance := INF
		for id in buttons:
			var b: Dictionary = buttons[id]
			var bounds := Rect2(b.center - b.size * 0.5, b.size)
			# Direct taps on the phone must stay exactly inside its field.
			if id != "phone_direct":
				bounds = bounds.grow(6.0 * unit)
			if bounds.has_point(pos):
				var d := pos.distance_squared_to(b.center)
				if d < distance:
					best = id
					distance = d
		return best

	func _is_point_on_overlay(pos: Vector2) -> bool:
		if controller_connected or (is_instance_valid(_panel) and _panel.visible):
			return false
		if _editing or _hit_button(pos) != "":
			return true
		if _stick_enabled() and pos.distance_to(_get_lstick_home()) <= 104.0 * unit * control_scale:
			return true
		return _cursor_enabled() and pos.distance_to(_get_rstick_home()) <= 60.0 * unit * control_scale

	func _stop_drag():
		_edit_finger = -1
		_edit_group = ""
		_edit_offset = Vector2.ZERO

	func _viewport_resized():
		_stop_drag()
		_rebuild_layout()

	func _notification(what: int):
		if what == NOTIFICATION_APPLICATION_FOCUS_OUT or what == NOTIFICATION_WM_WINDOW_FOCUS_OUT:
			_release_all_inputs()
			_stop_drag()
			_consumed_fingers.clear()
			_swallow_mouse_release = false
			if _prefs_timer >= 0.0:
				_save_prefs()
		elif what == NOTIFICATION_APPLICATION_FOCUS_IN:
			call_deferred("_refresh_controller")

	func _exit_tree():
		_release_all_inputs()
		if _prefs_timer >= 0.0:
			_save_prefs()

	func go_back():
		if _editing:
			_end_edit(false)
		elif _modal_active:
			_close_settings()
		else:
			pulse_joy_button(JOY_BUTTON_START)

	func _input(event: InputEvent):
		if event.device == Utils.TOUCH_INPUT_DEVICE:
			return
		if controller_connected:
			if event is InputEventMouseMotion and _consumed_fingers.is_empty():
				Utils.note_real_pointer(event.position)
			elif (event is InputEventScreenTouch or event is InputEventScreenDrag) and not _consumed_fingers.has(event.index):
				Utils.note_real_pointer(event.position)
			# Finish only previously owned fingers. All new touches pass through.
			if event is InputEventScreenTouch and not event.pressed:
				if _handle_touch_up(event.index):
					_swallow_mouse_release = false
					get_viewport().set_input_as_handled()
			elif event is InputEventScreenDrag and _consumed_fingers.has(event.index):
				get_viewport().set_input_as_handled()
			elif event is InputEventMouseButton and _swallow_mouse_release:
				_swallow_mouse_release = event.pressed
				get_viewport().set_input_as_handled()
			return
		if is_instance_valid(_panel) and _panel.visible:
			if event is InputEventScreenTouch and not event.pressed:
				_consumed_fingers.erase(event.index)
				_swallow_mouse_release = false
			if event is InputEventMouseButton and _swallow_mouse_release:
				_swallow_mouse_release = event.pressed
				get_viewport().set_input_as_handled()
				return
			if event.is_action_pressed("ui_cancel"):
				_close_settings()
				get_viewport().set_input_as_handled()
			return
		if event is InputEventScreenTouch:
			if event.pressed:
				if _handle_touch_down(event.index, event.position):
					_consumed_fingers[event.index] = true
					_swallow_mouse_release = true
					get_viewport().set_input_as_handled()
				else:
					Utils.note_real_pointer(event.position)
			elif _handle_touch_up(event.index):
				get_viewport().set_input_as_handled()
		elif event is InputEventScreenDrag:
			if _handle_touch_drag(event.index, event.position):
				get_viewport().set_input_as_handled()
			else:
				Utils.note_real_pointer(event.position)
		elif event is InputEventMouseMotion:
			if _swallow_mouse_release or not _consumed_fingers.is_empty() or _is_point_on_overlay(event.position):
				get_viewport().set_input_as_handled()
			else:
				Utils.note_real_pointer(event.position)
		elif event is InputEventMouseButton:
			if _swallow_mouse_release or _is_point_on_overlay(event.position) or not _consumed_fingers.is_empty():
				_swallow_mouse_release = event.pressed
				get_viewport().set_input_as_handled()

	func _utility(id: String):
		match id:
			"settings": _open_settings()
			"edit_done": _end_edit(true)
			"edit_cancel": _end_edit(false)
			"edit_reset":
				_stop_drag()
				for key in positions.keys():
					if key.begins_with(_editor_context + "/"):
						positions.erase(key)
				_rebuild_layout()

	func _handle_touch_down(idx: int, pos: Vector2) -> bool:
		if _consumed_fingers.has(idx):
			return true
		var hit := _hit_button(pos)
		if hit != "" and buttons[hit].kind == "utility":
			_utility(hit)
			return true
		if _editing:
			_begin_drag(idx, pos, hit)
			return true
		if hit != "":
			finger_btn[idx] = hit
			finger_kind[idx] = buttons[hit].kind
			_press_button(hit)
			queue_redraw()
			return true
		if _stick_enabled() and lstick_finger == -1 and pos.distance_to(_get_lstick_home()) <= 104.0 * unit * control_scale:
			lstick_finger = idx
			lstick_origin = _get_lstick_home()
			_update_lstick(pos)
			queue_redraw()
			return true
		if _cursor_enabled() and rstick_finger == -1 and pos.distance_to(_get_rstick_home()) <= 60.0 * unit * control_scale:
			rstick_finger = idx
			rstick_origin = _get_rstick_home()
			_update_rstick(pos)
			queue_redraw()
			return true
		return false

	func _handle_touch_drag(idx: int, pos: Vector2) -> bool:
		if _editing:
			if idx == _edit_finger:
				_drag_group(pos)
			return true
		if idx == lstick_finger:
			_update_lstick(pos)
			queue_redraw()
			return true
		if idx == rstick_finger:
			_update_rstick(pos)
			queue_redraw()
			return true
		if finger_btn.has(idx):
			var old: String = finger_btn[idx]
			# Slide only across movement/rhythm pads, never into Pause or Send.
			if finger_kind.get(idx, "") in ["move", "rhythm"]:
				var hit := _hit_button(pos)
				if hit != "" and not buttons[hit].kind in ["move", "rhythm"]:
					hit = ""
				if hit != old:
					_release_button(old)
					finger_btn[idx] = hit
					if hit != "":
						_press_button(hit)
					queue_redraw()
			return true
		return _consumed_fingers.has(idx)

	func _handle_touch_up(idx: int) -> bool:
		var consumed := _consumed_fingers.has(idx)
		_consumed_fingers.erase(idx)
		if idx == _edit_finger:
			_edit_finger = -1
			_edit_group = ""
			return true
		if idx == lstick_finger:
			lstick_finger = -1
			lstick_vec = Vector2.ZERO
			_set_lstick_nav_dir("")
			_emit_axis(JOY_AXIS_LEFT_X, 0.0)
			_emit_axis(JOY_AXIS_LEFT_Y, 0.0)
			queue_redraw()
			return true
		if idx == rstick_finger:
			rstick_finger = -1
			rstick_vec = Vector2.ZERO
			_emit_axis(JOY_AXIS_RIGHT_X, 0.0)
			_emit_axis(JOY_AXIS_RIGHT_Y, 0.0)
			queue_redraw()
			return true
		if finger_btn.has(idx):
			var id: String = finger_btn[idx]
			finger_btn.erase(idx)
			finger_kind.erase(idx)
			_release_button(id)
			queue_redraw()
			return true
		return consumed

	func _update_lstick(pos: Vector2):
		var max_r := 72.0 * unit * control_scale
		var delta := pos - lstick_origin
		if delta.length() > max_r:
			delta = delta.normalized() * max_r
		lstick_current = lstick_origin + delta
		var v := delta / max_r
		if v.length() < 0.16:
			v = Vector2.ZERO
		lstick_vec = v
		_emit_axis(JOY_AXIS_LEFT_X, v.x)
		_emit_axis(JOY_AXIS_LEFT_Y, v.y)

		# Discrete menu navigation + slider repeat when pushing stick past threshold
		var nav_dir := ""
		if v.length() >= 0.52:
			if absf(v.x) > absf(v.y):
				nav_dir = "right" if v.x > 0.0 else "left"
			else:
				nav_dir = "down" if v.y > 0.0 else "up"
		_set_lstick_nav_dir(nav_dir)

	func _set_lstick_nav_dir(dir: String):
		if _lstick_nav_dir == dir:
			return
		_lstick_nav_dir = dir
		if dir != "":
			_ensure_menu_focus()
			_start_nav_repeat(dir)
		else:
			_stop_nav_repeat()

	func _update_rstick(pos: Vector2):
		var max_r := 42.0 * unit * control_scale
		var delta := pos - rstick_origin
		if delta.length() > max_r:
			delta = delta.normalized() * max_r
		rstick_current = rstick_origin + delta
		var v := delta / max_r
		if v.length() < 0.18:
			v = Vector2.ZERO
		rstick_vec = v
		_emit_axis(JOY_AXIS_RIGHT_X, v.x)
		_emit_axis(JOY_AXIS_RIGHT_Y, v.y)

	func _press_button(id: String):
		var cnt: int = btn_pressed_count.get(id, 0) + 1
		btn_pressed_count[id] = cnt
		if cnt > 1 or not buttons.has(id):
			return
		var b: Dictionary = buttons[id]
		if id == "btn_a":
			_phone_stage = _phone_state()
		var typing: bool = b.kind == "typing" or (id == "btn_a" and _phone_stage == "typing")
		var jb: int = -1 if typing else int(b.joy_btn)
		var arr: String = b["arrow"]
		var act: String = "k_interact" if typing else str(b.extra_action)
		if id == "btn_skip":
			var skip_action := _active_skip_action()
			if skip_action == "ui_cancel":
				jb = JOY_BUTTON_B
			elif skip_action == "skip":
				jb = -1
				act = "skip"
		_button_routes[id] = {"joy": jb, "action": act, "typing": typing}

		if b["kind"] == "move":
			_ensure_menu_focus()
			_start_nav_repeat(arr)
			_set_dpad_move_strength(arr, true)
		elif jb == JOY_BUTTON_A:
			_ensure_menu_focus()

		if typing:
			_emit_typing_key(true)
		if b["kind"] == "rhythm":
			_emit_rhythm_key(arr, true)
		elif jb >= 0:
			_emit_joy_btn(jb, true)
		elif jb == -2:
			_emit_axis(JOY_AXIS_TRIGGER_LEFT, 1.0)

		if act != "" and not (act in ["move_up", "move_down", "move_left", "move_right"]):
			_emit_action(act, true)

	func _release_button(id: String):
		if id == "":
			return
		if not btn_pressed_count.has(id):
			return
		var cnt: int = btn_pressed_count.get(id, 0) - 1
		if cnt > 0:
			btn_pressed_count[id] = cnt
			return
		btn_pressed_count.erase(id)
		if not buttons.has(id):
			return
		var b: Dictionary = buttons[id]
		var route: Dictionary = _button_routes.get(id, {"joy": b.joy_btn, "action": b.extra_action, "typing": b.kind == "typing"})
		_button_routes.erase(id)
		var jb: int = route.joy
		var arr: String = b["arrow"]

		if b["kind"] == "move":
			if _held_nav_dir == arr:
				_stop_nav_repeat()
			_set_dpad_move_strength(arr, false)

		if route.typing:
			_emit_typing_key(false)
		if b["kind"] == "rhythm":
			_emit_rhythm_key(arr, false)
		elif jb >= 0:
			_emit_joy_btn(jb, false)
		elif jb == -2:
			_emit_axis(JOY_AXIS_TRIGGER_LEFT, 0.0)

		var act: String = route.action
		if act != "" and not (act in ["move_up", "move_down", "move_left", "move_right"]):
			_emit_action(act, false)

	func _set_dpad_move_strength(dir: String, pressed: bool):
		if pressed:
			_owned_move_dirs[dir] = true
		else:
			_owned_move_dirs.erase(dir)
		var move_act := "move_" + dir
		var cmove_act := "c_move_" + dir
		if InputMap.has_action(move_act):
			if pressed:
				Input.action_press(move_act, 1.0)
			else:
				Input.action_release(move_act)
		if InputMap.has_action(cmove_act):
			if pressed:
				Input.action_press(cmove_act, 1.0)
			else:
				Input.action_release(cmove_act)
		# Also send InputEventAction for move_* so scenes checking event.is_action_pressed("move_up") receive it
		if InputMap.has_action(move_act):
			var ev := InputEventAction.new()
			ev.device = Utils.TOUCH_INPUT_DEVICE
			ev.action = move_act
			ev.pressed = pressed
			ev.strength = 1.0 if pressed else 0.0
			_dispatch_event(ev)

	func _start_nav_repeat(dir: String):
		if _menu_focus_scope() == null:
			return
		_held_nav_dir = dir
		_held_nav_timer = 0.0
		_held_nav_repeating = false

	func _stop_nav_repeat():
		_held_nav_dir = ""
		_held_nav_timer = 0.0
		_held_nav_repeating = false

	func _pulse_nav_echo(dir: String):
		if _menu_focus_scope() == null:
			_stop_nav_repeat()
			return
		_ensure_menu_focus()
		var keycode := KEY_NONE
		if dir == "up":
			keycode = KEY_UP
		elif dir == "down":
			keycode = KEY_DOWN
		elif dir == "left":
			keycode = KEY_LEFT
		elif dir == "right":
			keycode = KEY_RIGHT
		if keycode == KEY_NONE:
			return
		var kd := InputEventKey.new()
		kd.keycode = keycode
		kd.physical_keycode = keycode
		kd.pressed = true
		kd.echo = true
		_dispatch_event(kd)
		var ku := InputEventKey.new()
		ku.keycode = keycode
		ku.physical_keycode = keycode
		ku.pressed = false
		_dispatch_event(ku)

	func _has_visible_subwindow(n: Node) -> bool:
		if n is Window and n != get_tree().root and (n as Window).visible:
			return true
		for ch in n.get_children():
			if _has_visible_subwindow(ch):
				return true
		return false

	func _ensure_menu_focus():
		var vp := get_viewport()
		if vp == null or vp.gui_get_focus_owner() != null:
			return
		var scope := _menu_focus_scope()
		if scope == null or _has_visible_subwindow(scope):
			return
		var target := _find_page_focus_target(scope)
		if target != null:
			target.grab_focus()

	func _menu_focus_scope() -> Node:
		# A movement press must never walk the whole 3D scene looking for UI.
		var pause_node := get_tree().root.get_node_or_null("PauseScreen")
		if is_instance_valid(pause_node) and pause_node.visible:
			return pause_node
		for menu in _menu_nodes:
			if _node_visible(menu):
				return menu
		var scene = get_tree().current_scene
		if is_instance_valid(scene) and scene.scene_file_path.begins_with("res://ui/screens/Game/"):
			return scene
		return null

	func _find_page_focus_target(n: Node) -> Control:
		if n == null:
			return null
		if n is CanvasItem and not n.visible:
			return null
		if n is CanvasLayer and not n.visible:
			return null
		# Check deepest active Page in PageContainer first
		if "_page_stack" in n and n._page_stack is Array and not n._page_stack.is_empty():
			var top_page = n._page_stack.back()
			if is_instance_valid(top_page) and top_page is Control and top_page.is_visible_in_tree():
				if "_persist_focus_control" in top_page and is_instance_valid(top_page._persist_focus_control) and top_page._persist_focus_control.is_visible_in_tree():
					return top_page._persist_focus_control
				if "focus_on_enter" in top_page and is_instance_valid(top_page.focus_on_enter) and top_page.focus_on_enter.is_visible_in_tree():
					return top_page.focus_on_enter
				var fallback := _find_first_focusable(top_page)
				if fallback != null:
					return fallback
		for i in range(n.get_child_count() - 1, -1, -1):
			var found := _find_page_focus_target(n.get_child(i))
			if found != null:
				return found
		return null

	func _find_first_focusable(n: Node) -> Control:
		if n is CanvasItem and not n.visible:
			return null
		if n is Control:
			var c := n as Control
			if c.focus_mode == Control.FOCUS_ALL and c.is_visible_in_tree():
				if not (c is BaseButton and (c as BaseButton).disabled):
					return c
		for ch in n.get_children():
			var res := _find_first_focusable(ch)
			if res != null:
				return res
		return null

	func _release_all_inputs():
		_stop_nav_repeat()
		_lstick_nav_dir = ""
		for id in btn_pressed_count.keys():
			btn_pressed_count[id] = 1
			_release_button(id)
		_button_routes.clear()
		for dir in _owned_move_dirs.keys():
			_set_dpad_move_strength(dir, false)
		finger_btn.clear()
		finger_kind.clear()
		if lstick_finger != -1:
			lstick_finger = -1
			lstick_vec = Vector2.ZERO
			_emit_axis(JOY_AXIS_LEFT_X, 0.0)
			_emit_axis(JOY_AXIS_LEFT_Y, 0.0)
		if rstick_finger != -1:
			rstick_finger = -1
			rstick_vec = Vector2.ZERO
			_emit_axis(JOY_AXIS_RIGHT_X, 0.0)
			_emit_axis(JOY_AXIS_RIGHT_Y, 0.0)

	func pulse_joy_button(jb: int):
		_emit_joy_btn(jb, true)
		get_tree().create_timer(0.06, true).timeout.connect(func(): _emit_joy_btn(jb, false))

	func _dispatch_event(event: InputEvent):
		Input.parse_input_event(event)

	func _emit_joy_btn(button_index: int, is_pressed: bool):
		var ev := InputEventJoypadButton.new()
		ev.device = Utils.TOUCH_INPUT_DEVICE
		ev.button_index = button_index as JoyButton
		ev.pressed = is_pressed
		ev.pressure = 1.0 if is_pressed else 0.0
		_dispatch_event(ev)

	func _emit_axis(axis: int, val: float):
		var ev := InputEventJoypadMotion.new()
		ev.device = Utils.TOUCH_INPUT_DEVICE
		ev.axis = axis as JoyAxis
		ev.axis_value = val
		_dispatch_event(ev)

	func _emit_action(action_name: String, is_pressed: bool):
		if not InputMap.has_action(action_name):
			return
		var count: int = _action_owners.get(action_name, 0)
		if is_pressed:
			_action_owners[action_name] = count + 1
			if count > 0:
				return
			Input.action_press(action_name)
		else:
			if count <= 0:
				return
			if count > 1:
				_action_owners[action_name] = count - 1
				return
			_action_owners.erase(action_name)
			Input.action_release(action_name)
		var ev := InputEventAction.new()
		ev.device = Utils.TOUCH_INPUT_DEVICE
		ev.action = action_name
		ev.pressed = is_pressed
		ev.strength = 1.0 if is_pressed else 0.0
		_dispatch_event(ev)

	func _emit_typing_key(pressed: bool):
		# PreTypeState requires a key event. An unmapped key starts its typing
		# animation without also pressing ui_accept and accidentally sending it.
		var event := InputEventKey.new()
		event.device = Utils.TOUCH_INPUT_DEVICE
		event.pressed = pressed
		_dispatch_event(event)

	func _emit_rhythm_key(direction: String, pressed: bool):
		var action := "rhythm_" + direction
		if not InputMap.has_action(action):
			return
		for binding in InputMap.action_get_events(action):
			if binding is InputEventKey:
				var event: InputEventKey = binding.duplicate()
				event.device = Utils.TOUCH_INPUT_DEVICE
				event.pressed = pressed
				event.echo = false
				_dispatch_event(event)
				return

	func _open_settings():
		if controller_connected:
			return
		_release_all_inputs()
		if not _modal_active:
			_settings_was_paused = Game.paused
			_settings_focus = get_viewport().gui_get_focus_owner()
			_modal_active = true
			FocusManager.push_focus("android_touch_settings")
			Game.paused = true
		_build_settings_panel()

	func _close_settings():
		if not _modal_active:
			return
		if _editing:
			positions = _edit_before.duplicate(true)
		_editing = false
		_edit_finger = -1
		_edit_group = ""
		_release_all_inputs()
		if is_instance_valid(_panel):
			_panel.queue_free()
		_panel = null
		_spacing_preview = null
		_settings_scroll = null
		_save_prefs()
		FocusManager.pop_focus("android_touch_settings")
		Game.paused = _settings_was_paused
		_modal_active = false
		if is_instance_valid(_settings_focus) and _settings_focus.is_visible_in_tree():
			_settings_focus.grab_focus()
		_refresh_context()

	func _panel_label(text: String, font_size: int = 20) -> Label:
		var label := Label.new()
		label.text = text
		label.add_theme_font_size_override("font_size", int(font_size * unit))
		label.add_theme_color_override("font_color", INK)
		return label

	func _button_style(fill: Color, outline: Color, radius: int = 12) -> StyleBoxFlat:
		var style := StyleBoxFlat.new()
		style.bg_color = fill
		style.border_color = outline
		style.set_border_width_all(maxi(1, int(unit)))
		style.set_corner_radius_all(int(radius * unit))
		style.content_margin_left = 18 * unit
		style.content_margin_right = 18 * unit
		style.content_margin_top = 10 * unit
		style.content_margin_bottom = 10 * unit
		return style

	func _style_control(control: Control):
		control.add_theme_font_size_override("font_size", int(21 * unit))
		control.add_theme_color_override("font_color", INK)
		control.add_theme_stylebox_override("normal", _button_style(Color(0.13,0.14,0.17), Color(0.30,0.31,0.34)))
		control.add_theme_stylebox_override("hover", _button_style(Color(0.19,0.20,0.24), ACCENT))
		control.add_theme_stylebox_override("pressed", _button_style(Color(0.24,0.23,0.22), ACCENT))
		control.add_theme_stylebox_override("focus", _button_style(Color(0,0,0,0), ACCENT))
		control.custom_minimum_size.y = 56 * unit

	func _settings_button(box: VBoxContainer, title: String, callback: Callable) -> Button:
		var button := Button.new()
		button.text = title
		_style_control(button)
		button.pressed.connect(callback)
		box.add_child(button)
		return button

	func _slider(box: VBoxContainer, title: String, low: float, high: float, step: float, current: float, callback: Callable):
		var row := HBoxContainer.new()
		var title_label := _panel_label(title)
		title_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		row.add_child(title_label)
		var value_label := _panel_label("%d%%" % roundi(current * 100))
		row.add_child(value_label)
		box.add_child(row)
		var slider := HSlider.new()
		slider.min_value = low
		slider.max_value = high
		slider.step = step
		slider.value = current
		slider.custom_minimum_size.y = 56 * unit
		slider.value_changed.connect(func(value):
			value_label.text = "%d%%" % roundi(value * 100)
			callback.call(value)
		)
		box.add_child(slider)
		return slider

	func _draw_spacing_preview():
		var preview := _spacing_preview
		if not is_instance_valid(preview):
			return
		var s := minf(preview.size.y / 470.0, preview.size.x / 980.0) * control_scale
		for rocker in [false, true]:
			var center := preview.size * Vector2(0.75 if rocker else 0.25, 0.5)
			var radius := (ROCKER_RADIUS if rocker else CROSS_RADIUS) * dpad_spacing * s
			var dims := (ROCKER_SIZE if rocker else CROSS_SIZE) * s
			for dir in [Vector2.LEFT, Vector2.RIGHT, Vector2.UP, Vector2.DOWN]:
				if rocker and dir.y != 0:
					continue
				var at: Vector2 = center + dir * radius
				var rect := Rect2(at - dims * 0.5, dims)
				preview.draw_rect(rect, Color(ACCENT, 0.2))
				preview.draw_rect(rect, Color(ACCENT, 0.8), false, maxf(1, unit))
				var tip: Vector2 = dir * 12.0 * s
				var side := tip.orthogonal() * 1.4
				preview.draw_polyline(PackedVector2Array([at - tip + side, at + tip, at - tip - side]), INK, maxf(1.5, 6 * s), true)

	func _option(box: VBoxContainer, title: String, items: Array, current: int, callback: Callable):
		box.add_child(_panel_label(title))
		var option := OptionButton.new()
		for item in items:
			option.add_item(item)
		option.selected = current
		_style_control(option)
		option.item_selected.connect(callback)
		box.add_child(option)

	func _check(box: VBoxContainer, title: String, current: bool, callback: Callable):
		var check := CheckButton.new()
		check.text = title
		check.button_pressed = current
		_style_control(check)
		check.toggled.connect(callback)
		box.add_child(check)

	func _build_settings_panel():
		if is_instance_valid(_panel):
			_panel.queue_free()
		_panel = Control.new()
		_panel.name = "TouchSettings"
		_panel.mouse_filter = Control.MOUSE_FILTER_STOP
		_panel.size = vp_size
		add_child(_panel)
		var shade := ColorRect.new()
		shade.color = Color(0.02,0.03,0.05,0.82)
		shade.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
		_panel.add_child(shade)
		var center := CenterContainer.new()
		_panel.add_child(center)
		center.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
		center.mouse_filter = Control.MOUSE_FILTER_IGNORE
		var card := PanelContainer.new()
		card.add_theme_stylebox_override("panel", _button_style(Color(0.075,0.085,0.105), Color(0.26,0.27,0.30), 18))
		center.add_child(card)
		_settings_scroll = ScrollContainer.new()
		_settings_scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
		card.add_child(_settings_scroll)
		var box := VBoxContainer.new()
		box.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		box.add_theme_constant_override("separation", int(12 * unit))
		_settings_scroll.add_child(box)
		var title := _panel_label(_t("Touch controls", "Сенсорное управление"), 28)
		box.add_child(title)
		var hint := _panel_label(_t("Controls hide automatically when a gamepad is connected.", "При подключении геймпада кнопки скрываются."), 17)
		hint.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
		box.add_child(hint)
		_slider(box, _t("Opacity", "Непрозрачность"), 0.15, 0.90, 0.01, base_alpha, func(value): base_alpha = value; _prefs_changed())
		_slider(box, _t("Button size", "Размер кнопок"), 0.75, 1.40, 0.05, control_scale, func(value): control_scale = value; _prefs_changed())
		var spacing_slider = _slider(box, _t("D-pad spacing", "Расстояние между стрелками"), 1.0, 2.0, 0.05, dpad_spacing, func(value): dpad_spacing = value; _prefs_changed())
		spacing_slider.name = "DpadSpacing"
		_spacing_preview = Control.new()
		_spacing_preview.custom_minimum_size.y = 148 * unit
		_spacing_preview.mouse_filter = Control.MOUSE_FILTER_IGNORE
		_spacing_preview.draw.connect(_draw_spacing_preview)
		box.add_child(_spacing_preview)
		_option(box, _t("Layout", "Режим управления"), [_t("Adaptive", "Адаптивный"), _t("Full controller", "Полный контроллер"), _t("Four rhythm pads", "Четыре ритм-кнопки")], layout_profile, _change_profile)
		_option(box, _t("Movement", "Движение"), [_t("Automatic", "Автоматически"), _t("Analog stick", "Аналоговый стик"), _t("Four directions", "Четыре направления"), _t("Left / right", "Влево / вправо")], movement_style, func(value): movement_style = value; _prefs_changed())
		_check(box, _t("Left-handed layout", "Управление для левши"), left_handed, func(value): left_handed = value; _prefs_changed())
		_check(box, _t("Show touch controls", "Показывать сенсорные кнопки"), ui_visible, func(value): ui_visible = value; _prefs_changed())
		_check(box, _t("Show Next button in dialogues", "Кнопка «Далее» в диалогах"), show_next, func(value): show_next = value; _prefs_changed())
		_settings_button(box, _t("Move controls...", "Изменить расположение…"), _start_edit)
		_settings_button(box, _t("Reset all touch settings", "Сбросить настройки управления"), _reset_settings)
		var done := _settings_button(box, _t("Done", "Готово"), _close_settings)
		_update_metrics()
		done.grab_focus()

	func _change_profile(value: int):
		layout_profile = value
		_rescan()
		_refresh_context()
		_prefs_changed()

	func _reset_settings():
		base_alpha = 0.48
		control_scale = 1.0
		dpad_spacing = DEFAULT_SPACING
		movement_style = 0
		layout_profile = 1
		left_handed = false
		show_next = false
		ui_visible = true
		positions.clear()
		_save_prefs()
		_build_settings_panel()
		_rebuild_layout()

	func _start_edit():
		_edit_before = positions.duplicate(true)
		_editing = true
		_editor_context = context
		if layout_profile == 1:
			_editor_context = "full"
		elif layout_profile == 2:
			_editor_context = "rhythm"
		elif context in ["menu", "story", "dialogue"]:
			_editor_context = "explore"
		if is_instance_valid(_panel):
			_panel.hide()
		_rebuild_layout()

	func _end_edit(save: bool):
		if not save:
			positions = _edit_before.duplicate(true)
		_editing = false
		_edit_finger = -1
		_edit_group = ""
		if save:
			_save_prefs()
		if is_instance_valid(_panel):
			_panel.show()
		_rebuild_layout()

	func _group_bounds(group: String) -> Rect2:
		var result := Rect2()
		var found := false
		for button in buttons.values():
			if button.group != group or not button.draw:
				continue
			var rect := Rect2(button.center - button.size * 0.5, button.size)
			result = result.merge(rect) if found else rect
			found = true
		if group == "move" and _stick_enabled():
			var r := Vector2.ONE * 100.0 * unit * control_scale
			return Rect2(_get_lstick_home() - r, r * 2.0)
		if group == "cursor" and _cursor_enabled():
			var r := Vector2.ONE * 56.0 * unit * control_scale
			return Rect2(_get_rstick_home() - r, r * 2.0)
		return result

	func _begin_drag(idx: int, pos: Vector2, hit: String):
		if _edit_finger != -1:
			return
		var group: String = buttons[hit].group if hit != "" else ""
		if group == "":
			for candidate in GROUP_NAMES:
				var bounds := _group_bounds(candidate)
				if bounds.has_area() and bounds.grow(10 * unit).has_point(pos):
					group = candidate
					break
		if group == "":
			return
		_edit_finger = idx
		_edit_group = group
		_edit_offset = pos - _group_bounds(group).get_center()

	func _drag_group(pos: Vector2):
		if _edit_group == "":
			return
		var bounds := _group_bounds(_edit_group)
		var half := bounds.size * 0.5
		var low := safe_rect.position + half
		var high := safe_rect.end - half
		var center := _clamp_center(pos - _edit_offset, low, high)
		var normalized := (center - safe_rect.position) / safe_rect.size
		if left_handed:
			normalized.x = 1.0 - normalized.x
		positions[_editor_context + "/" + _edit_group] = normalized
		_rebuild_layout()

	func _draw_chevron(center: Vector2, direction: String, size_px: float, color: Color):
		var points := PackedVector2Array([Vector2(-0.4,-0.7), Vector2(0.4,0), Vector2(-0.4,0.7)])
		var angle := 0.0
		match direction:
			"left": angle = PI
			"up": angle = -PI * 0.5
			"down": angle = PI * 0.5
		for i in range(points.size()):
			points[i] = center + points[i].rotated(angle) * size_px
		draw_polyline(points, color, maxf(2.0 * unit, size_px * 0.15), true)

	func _draw_symbol(center: Vector2, symbol: String, radius: float, color: Color):
		if symbol in ["up", "down", "left", "right"]:
			_draw_chevron(center, symbol, radius, color)
		elif symbol == "pause":
			for x in [-0.28, 0.28]:
				draw_line(center + Vector2(x,-0.65) * radius, center + Vector2(x,0.65) * radius, color, 3 * unit, true)
		elif symbol == "settings":
			for i in range(3):
				var y := (i - 1) * radius * 0.62
				draw_line(center + Vector2(-radius,y), center + Vector2(radius,y), color, 1.5 * unit, true)
				var x := radius * (0.4 if i == 1 else -0.4)
				draw_circle(center + Vector2(x,y), 3 * unit, color)

	func _draw_stick(home: Vector2, current: Vector2, active: bool, radius: float):
		var alpha := minf(1.0, base_alpha + (0.18 if active else 0.0))
		draw_circle(home, radius, Color(0.06,0.07,0.09,alpha * 0.65))
		draw_arc(home, radius, 0, TAU, 48, Color(INK, alpha * 0.7), 1.4 * unit, true)
		draw_circle(current if active else home, radius * 0.37, Color(INK, alpha * 0.78))

	func _draw():
		if controller_connected:
			return
		var u := unit
		var s := u * control_scale
		if _stick_enabled():
			_draw_stick(_get_lstick_home(), lstick_current, lstick_finger != -1, 84 * s)
		if _cursor_enabled():
			_draw_stick(_get_rstick_home(), rstick_current, rstick_finger != -1, 44 * s)
		for id in buttons:
			var button: Dictionary = buttons[id]
			if not button.draw:
				continue
			var pressed: bool = btn_pressed_count.get(id, 0) > 0
			var utility: bool = button.kind == "utility"
			var alpha := maxf(base_alpha, 0.45) if utility else base_alpha
			if pressed:
				alpha = minf(alpha + 0.24, 1.0)
			var color := ACCENT if id in ["primary", "btn_a"] else INK
			var rect := Rect2(button.center - button.size * 0.5, button.size)
			if id in ["btn_a", "btn_b", "btn_x", "btn_y"]:
				# Godot 4.1 rounded StyleBox circles have a seam on Adreno.
				var radius := minf(button.size.x, button.size.y) * 0.5
				draw_circle(button.center, radius, Color(0.07,0.08,0.10,alpha * (0.9 if pressed else 0.6)))
				draw_arc(button.center, radius, 0, TAU, 64, Color(color, alpha * (0.9 if pressed else 0.65)), maxf(1.0, unit), true)
			else:
				draw_style_box(button.pressed_style if pressed else button.normal_style, rect)
			var foreground := Color(color, minf(alpha * 1.5, 1.0))
			if button.arrow != "":
				_draw_symbol(button.center, button.arrow, 17.0 * (u if utility or id == "pause" else s), foreground)
			elif button.draw_font != null and not button.draw_text.is_empty():
				draw_string(button.draw_font, button.center + button.text_offset, button.draw_text, HORIZONTAL_ALIGNMENT_LEFT, -1, button.draw_font_size, foreground)
		if not _editing and not _modal_active and Utils.touch_cursor_visible:
			var point: Vector2 = Utils.get_game_cursor_position()
			draw_circle(point, 7 * u, Color(0.03,0.04,0.06,0.85))
			draw_arc(point, 7 * u, 0, TAU, 32, Color(INK,0.95), 1.8 * u, true)
			draw_circle(point, 1.8 * u, ACCENT)
		if _editing:
			for group in GROUP_NAMES:
				var bounds := _group_bounds(group)
				if bounds.has_area():
					draw_rect(bounds.grow(8 * u), Color(ACCENT,0.55), false, 1.0 * u)
			var font := ThemeDB.fallback_font
			if font != null:
				var hint := _t("Drag a control group. The game is paused.", "Перетаскивайте группы кнопок. Игра на паузе.")
				draw_string(font, Vector2(vp_size.x * 0.2, safe_rect.end.y - 6 * u), hint, HORIZONTAL_ALIGNMENT_CENTER, vp_size.x * 0.6, roundi(19 * u), INK)
