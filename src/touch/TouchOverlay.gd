class TouchOverlayLayer extends CanvasLayer:
	var hud: TouchOverlayControl

	func _init():
		layer = 128
		process_mode = Node.PROCESS_MODE_ALWAYS

	func _ready():
		hud = TouchOverlayControl.new()
		add_child(hud)

	func trigger_back_or_pause():
		if hud != null:
			hud.pulse_joy_button(JOY_BUTTON_START)


class TouchOverlayControl extends Control:
	const CFG_PATH = "user://touch_controls.cfg"
	const OPACITY_LEVELS = [0.45, 0.70, 0.24]
	const REPEAT_DELAY = 0.32
	const REPEAT_INTERVAL = 0.06

	var ui_visible := true
	var dpad_mode := true
	var rhythm_mode := false
	var auto_rhythm := false
	var opacity_idx := 0
	var base_alpha := 0.45

	var vp_size := Vector2(1560.0, 720.0)

	# Left stick state
	var lstick_finger := -1
	var lstick_origin := Vector2.ZERO
	var lstick_current := Vector2.ZERO
	var lstick_vec := Vector2.ZERO
	var _lstick_nav_dir := ""

	# Right mini-stick state (for c_rstick_* scrolling / carousels / lab board)
	var rstick_finger := -1
	var rstick_origin := Vector2.ZERO
	var rstick_current := Vector2.ZERO
	var rstick_vec := Vector2.ZERO

	# Button definitions rebuilt on resize: id -> Dictionary
	var buttons := {}
	# finger_index -> button_id
	var finger_btn := {}
	# button_id -> press_count
	var btn_pressed_count := {}
	var _owned_move_dirs := {}

	# Emulated mouse guard (prevents Android mouse-from-touch from stealing/clearing GUI focus!)
	var _swallow_mouse_release := false

	# Hold-to-repeat for directional navigation & sliders ("up", "down", "left", "right")
	var _held_nav_dir := ""
	var _held_nav_timer := 0.0
	var _held_nav_repeating := false

	var _rhythm_check_timer := 0.0

	func _init():
		mouse_filter = Control.MOUSE_FILTER_IGNORE
		process_mode = Node.PROCESS_MODE_ALWAYS

	func _ready():
		_load_prefs()
		get_viewport().size_changed.connect(_rebuild_layout)
		_rebuild_layout()

	func _load_prefs():
		var cfg := ConfigFile.new()
		if cfg.load(CFG_PATH) == OK:
			ui_visible = cfg.get_value("touch", "visible", true)
			dpad_mode = cfg.get_value("touch", "dpad_mode", true)
			opacity_idx = clampi(int(cfg.get_value("touch", "opacity_idx", 0)), 0, OPACITY_LEVELS.size() - 1)
			base_alpha = OPACITY_LEVELS[opacity_idx]

	func _save_prefs():
		var cfg := ConfigFile.new()
		cfg.set_value("touch", "visible", ui_visible)
		cfg.set_value("touch", "dpad_mode", dpad_mode)
		cfg.set_value("touch", "opacity_idx", opacity_idx)
		cfg.save(CFG_PATH)

	func _process(delta: float):
		# Directional auto-repeat for menu scrolling and Settings sliders
		if _held_nav_dir != "":
			_held_nav_timer += delta
			if not _held_nav_repeating:
				if _held_nav_timer >= REPEAT_DELAY:
					_held_nav_repeating = true
					_held_nav_timer = 0.0
					_pulse_nav_echo(_held_nav_dir)
			elif _held_nav_timer >= REPEAT_INTERVAL:
				_held_nav_timer = 0.0
				_pulse_nav_echo(_held_nav_dir)

		_rhythm_check_timer += delta
		if _rhythm_check_timer >= 0.6:
			_rhythm_check_timer = 0.0
			var cur_vp := get_viewport_rect().size
			if cur_vp.x > 100.0 and cur_vp != vp_size:
				_rebuild_layout()
			var found_rhythm := false
			if not Game.paused:
				found_rhythm = _detect_rhythm_scene(get_tree().current_scene)
			if found_rhythm != auto_rhythm:
				_release_all_inputs()
				auto_rhythm = found_rhythm
				_rebuild_layout()

	func _detect_rhythm_scene(n: Node) -> bool:
		if n == null:
			return false
		var sp := n.scene_file_path
		if sp != "" and sp.begins_with("res://modules/rhythm-minigame/"):
			if n is CanvasItem and not n.is_visible_in_tree():
				return false
			if n is Node3D and not n.is_visible_in_tree():
				return false
			return true
		for c in n.get_children():
			if _detect_rhythm_scene(c):
				return true
		return false

	func _get_lstick_home() -> Vector2:
		return Vector2(174.0, vp_size.y - 160.0)

	func _get_rstick_home() -> Vector2:
		return Vector2(vp_size.x - 360.0, vp_size.y - 92.0)

	func _rebuild_layout():
		_release_all_inputs()
		buttons.clear()
		var rect_sz := get_viewport_rect().size
		if rect_sz.x > 100.0 and rect_sz.y > 100.0:
			vp_size = rect_sz
		size = vp_size
		var w := vp_size.x
		var h := vp_size.y

		# Top-left compact mini toolbar (clear of Settings tabs x=315..1225 and Main Menu TitleCard y>=64)
		var top_y := 24.0
		buttons["toggle_vis"] = _make_pill("toggle_vis", Vector2(36.0, top_y),  Vector2(52.0, 30.0), "HIDE" if ui_visible else "UI", Color(0.85, 0.90, 1.0), -1, "", "")
		if not ui_visible:
			queue_redraw()
			return

		buttons["opacity"] = _make_pill("opacity", Vector2(94.0, top_y),  Vector2(52.0, 30.0), "OPAC", Color(0.85, 0.90, 1.0), -1, "", "")
		buttons["rhythm"]  = _make_pill("rhythm",  Vector2(148.0, top_y), Vector2(44.0, 30.0), "4K", Color(0.98, 0.72, 1.0) if _is_rhythm_active() else Color(0.85, 0.90, 1.0), -1, "", "")
		buttons["mode"]    = _make_pill("mode",    Vector2(204.0, top_y), Vector2(56.0, 30.0), "STICK" if dpad_mode else "DPAD", Color(0.85, 0.90, 1.0), -1, "", "")
		buttons["pause"]   = _make_pill("pause",   Vector2(270.0, top_y), Vector2(64.0, 30.0), "PAUSE", Color(1.0, 0.90, 0.70), JOY_BUTTON_START, "", "")

		if _is_rhythm_active():
			# 4 wide, low-latency arcade rhythm pads across the bottom + B/Back
			var lane_w := minf(220.0, (w - 200.0) * 0.25)
			var lane_h := 132.0
			var start_x := (w - lane_w * 4.0 - 36.0) * 0.5 + lane_w * 0.5
			var lane_y := h - 86.0
			buttons["r_left"]  = _make_pill("r_left",  Vector2(start_x + (lane_w + 12.0) * 0.0, lane_y), Vector2(lane_w, lane_h), "", Color(0.45, 0.75, 1.0), JOY_BUTTON_LEFT_SHOULDER, "", "left")
			buttons["r_down"]  = _make_pill("r_down",  Vector2(start_x + (lane_w + 12.0) * 1.0, lane_y), Vector2(lane_w, lane_h), "", Color(0.45, 0.95, 0.65), JOY_BUTTON_DPAD_DOWN, "", "down")
			buttons["r_up"]    = _make_pill("r_up",    Vector2(start_x + (lane_w + 12.0) * 2.0, lane_y), Vector2(lane_w, lane_h), "", Color(1.0, 0.88, 0.40), JOY_BUTTON_Y, "", "up")
			buttons["r_right"] = _make_pill("r_right", Vector2(start_x + (lane_w + 12.0) * 3.0, lane_y), Vector2(lane_w, lane_h), "", Color(1.0, 0.55, 0.55), JOY_BUTTON_RIGHT_SHOULDER, "", "right")
			buttons["btn_b"]   = _make_circle("btn_b", Vector2(w - 58.0, h - 210.0), 34.0, "B", Color(0.98, 0.48, 0.48), JOY_BUTTON_B, "", "")
			queue_redraw()
			return

		# Left D-Pad buttons (when dpad_mode == true)
		if dpad_mode:
			var dc := _get_lstick_home()
			var step := 68.0
			var dr := 38.0
			buttons["d_up"]    = _make_circle("d_up",    dc + Vector2(0, -step), dr, "", Color(0.85, 0.90, 1.0), JOY_BUTTON_DPAD_UP, "move_up", "up")
			buttons["d_down"]  = _make_circle("d_down",  dc + Vector2(0, step),  dr, "", Color(0.85, 0.90, 1.0), JOY_BUTTON_DPAD_DOWN, "move_down", "down")
			buttons["d_left"]  = _make_circle("d_left",  dc + Vector2(-step, 0), dr, "", Color(0.85, 0.90, 1.0), JOY_BUTTON_DPAD_LEFT, "move_left", "left")
			buttons["d_right"] = _make_circle("d_right", dc + Vector2(step, 0),  dr, "", Color(0.85, 0.90, 1.0), JOY_BUTTON_DPAD_RIGHT, "move_right", "right")

		# Right Action Diamond (A, B, X, Y)
		var rc := Vector2(w - 172.0, h - 156.0)
		var d_off := 74.0
		var br := 40.0
		buttons["btn_a"] = _make_circle("btn_a", rc + Vector2(0, d_off),  br + 3.0, "A", Color(0.38, 0.92, 0.56), JOY_BUTTON_A, "k_interact", "")
		buttons["btn_b"] = _make_circle("btn_b", rc + Vector2(d_off, 0),  br,       "B", Color(0.98, 0.48, 0.48), JOY_BUTTON_B, "", "")
		buttons["btn_x"] = _make_circle("btn_x", rc + Vector2(-d_off, 0), br,       "X", Color(0.45, 0.72, 1.00), JOY_BUTTON_X, "", "")
		buttons["btn_y"] = _make_circle("btn_y", rc + Vector2(0, -d_off), br,       "Y", Color(1.00, 0.85, 0.35), JOY_BUTTON_Y, "", "")

		# True Shoulder Buttons (LB = JOY_BUTTON_LEFT_SHOULDER, RB = JOY_BUTTON_RIGHT_SHOULDER) & Skip
		buttons["btn_lb"]   = _make_pill("btn_lb",   rc + Vector2(-84.0, -144.0), Vector2(68.0, 36.0), "LB",   Color(0.82, 0.88, 1.00), JOY_BUTTON_LEFT_SHOULDER, "", "")
		buttons["btn_skip"] = _make_pill("btn_skip", rc + Vector2(0.0, -144.0),   Vector2(74.0, 36.0), "SKIP", Color(0.95, 0.85, 0.60), -2, "skip_text", "")
		buttons["btn_rb"]   = _make_pill("btn_rb",   rc + Vector2(84.0, -144.0),  Vector2(68.0, 36.0), "RB",   Color(0.82, 0.88, 1.00), JOY_BUTTON_RIGHT_SHOULDER, "", "")

		queue_redraw()

	func _is_rhythm_active() -> bool:
		return rhythm_mode or auto_rhythm

	func _make_circle(id: String, center: Vector2, radius: float, label: String, col: Color, joy_btn: int, extra_action: String, arrow: String) -> Dictionary:
		return {
			"id": id, "shape": "circle", "center": center, "radius": radius,
			"label": label, "color": col, "joy_btn": joy_btn, "extra_action": extra_action, "arrow": arrow
		}

	func _make_pill(id: String, center: Vector2, rect_size: Vector2, label: String, col: Color, joy_btn: int, extra_action: String, arrow: String) -> Dictionary:
		return {
			"id": id, "shape": "pill", "center": center, "size": rect_size,
			"label": label, "color": col, "joy_btn": joy_btn, "extra_action": extra_action, "arrow": arrow
		}

	func _hit_button(pos: Vector2) -> String:
		var best_id := ""
		var best_dist := 999999.0
		for id in buttons.keys():
			var b: Dictionary = buttons[id]
			if b["shape"] == "circle":
				var r: float = b["radius"] + 12.0
				var d := pos.distance_to(b["center"])
				if d <= r and d < best_dist:
					best_dist = d
					best_id = id
			else:
				var sz: Vector2 = b["size"] + Vector2(12.0, 12.0)
				var rect := Rect2(b["center"] - sz * 0.5, sz)
				if rect.has_point(pos):
					var d := pos.distance_to(b["center"])
					if d < best_dist:
						best_dist = d
						best_id = id
		return best_id

	func _is_point_on_overlay(pos: Vector2) -> bool:
		if _hit_button(pos) != "":
			return true
		if not ui_visible or _is_rhythm_active():
			return false
		if not dpad_mode:
			var home := _get_lstick_home()
			if pos.distance_to(home) <= 138.0 or (pos.x <= 300.0 and pos.y >= vp_size.y - 300.0):
				return true
		else:
			if pos.distance_to(_get_lstick_home()) <= 122.0:
				return true
		if pos.distance_to(_get_rstick_home()) <= 60.0:
			return true
		return false

	func _notification(what: int):
		if what == NOTIFICATION_APPLICATION_FOCUS_OUT or what == NOTIFICATION_WM_WINDOW_FOCUS_OUT:
			_release_all_inputs()
			_swallow_mouse_release = false

	func _exit_tree():
		_release_all_inputs()

	func _input(event: InputEvent):
		if event.device == Utils.TOUCH_INPUT_DEVICE:
			return
		if event is InputEventScreenTouch:
			var st := event as InputEventScreenTouch
			if st.pressed:
				if _handle_touch_down(st.index, st.position):
					get_viewport().set_input_as_handled()
			else:
				if _handle_touch_up(st.index):
					get_viewport().set_input_as_handled()
		elif event is InputEventScreenDrag:
			var sd := event as InputEventScreenDrag
			if _handle_touch_drag(sd.index, sd.position):
				get_viewport().set_input_as_handled()
		elif event is InputEventMouseButton:
			# Block ALL emulated mouse clicks over virtual buttons/sticks BEFORE and AFTER touch!
			var mb := event as InputEventMouseButton
			if mb.pressed:
				if _is_point_on_overlay(mb.position) or finger_btn.size() > 0 or lstick_finger != -1 or rstick_finger != -1:
					_swallow_mouse_release = true
					get_viewport().set_input_as_handled()
			else:
				if _swallow_mouse_release or _is_point_on_overlay(mb.position) or finger_btn.size() > 0 or lstick_finger != -1 or rstick_finger != -1:
					_swallow_mouse_release = false
					get_viewport().set_input_as_handled()
		elif event is InputEventMouseMotion:
			var mm := event as InputEventMouseMotion
			if _swallow_mouse_release or _is_point_on_overlay(mm.position) or finger_btn.size() > 0 or lstick_finger != -1 or rstick_finger != -1:
				get_viewport().set_input_as_handled()

	func _handle_touch_down(idx: int, pos: Vector2) -> bool:
		var hit := _hit_button(pos)
		if hit != "":
			if hit == "toggle_vis":
				ui_visible = not ui_visible
				_release_all_inputs()
				_save_prefs()
				_rebuild_layout()
				return true
			elif hit == "opacity":
				opacity_idx = (opacity_idx + 1) % OPACITY_LEVELS.size()
				base_alpha = OPACITY_LEVELS[opacity_idx]
				_save_prefs()
				queue_redraw()
				return true
			elif hit == "mode":
				dpad_mode = not dpad_mode
				_release_all_inputs()
				_save_prefs()
				_rebuild_layout()
				return true
			elif hit == "rhythm":
				_release_all_inputs()
				rhythm_mode = not rhythm_mode
				_rebuild_layout()
				return true

			finger_btn[idx] = hit
			_press_button(hit)
			queue_redraw()
			return true

		if not ui_visible or _is_rhythm_active():
			return false

		# Left analog stick grab zone
		if not dpad_mode and lstick_finger == -1:
			var home := _get_lstick_home()
			if pos.distance_to(home) <= 138.0 or (pos.x <= 300.0 and pos.y >= vp_size.y - 300.0):
				lstick_finger = idx
				lstick_origin = home
				lstick_current = pos
				_update_lstick(pos)
				queue_redraw()
				return true

		# Right mini-stick grab zone
		if rstick_finger == -1:
			var rhome := _get_rstick_home()
			if pos.distance_to(rhome) <= 60.0:
				rstick_finger = idx
				rstick_origin = rhome
				rstick_current = pos
				_update_rstick(pos)
				queue_redraw()
				return true

		return false

	func _handle_touch_drag(idx: int, pos: Vector2) -> bool:
		if idx == lstick_finger:
			lstick_current = pos
			_update_lstick(pos)
			queue_redraw()
			return true
		if idx == rstick_finger:
			rstick_current = pos
			_update_rstick(pos)
			queue_redraw()
			return true
		if finger_btn.has(idx):
			var old_btn: String = finger_btn[idx]
			var new_btn := _hit_button(pos)
			if new_btn != old_btn and not (new_btn in ["toggle_vis", "opacity", "mode", "rhythm", "pause"]):
				if old_btn != "":
					_release_button(old_btn)
				finger_btn[idx] = new_btn
				if new_btn != "":
					_press_button(new_btn)
				queue_redraw()
			return true
		return false

	func _handle_touch_up(idx: int) -> bool:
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
			var bid: String = finger_btn[idx]
			finger_btn.erase(idx)
			_release_button(bid)
			queue_redraw()
			return true
		return false

	func _update_lstick(pos: Vector2):
		var max_r := 80.0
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
		var max_r := 42.0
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
		var jb: int = b["joy_btn"]
		var arr: String = b["arrow"]

		if arr != "" and not _is_rhythm_active():
			_ensure_menu_focus()
			_start_nav_repeat(arr)
			_set_dpad_move_strength(arr, true)
		elif jb == JOY_BUTTON_A:
			_ensure_menu_focus()

		if jb >= 0:
			_emit_joy_btn(jb, true)
		elif jb == -2:
			_emit_axis(JOY_AXIS_TRIGGER_LEFT, 1.0)

		var act: String = b["extra_action"]
		if act != "" and not (act in ["move_up", "move_down", "move_left", "move_right"]):
			_emit_action(act, true)

	func _release_button(id: String):
		if id == "":
			return
		var cnt: int = btn_pressed_count.get(id, 0) - 1
		if cnt > 0:
			btn_pressed_count[id] = cnt
			return
		btn_pressed_count.erase(id)
		if not buttons.has(id):
			return
		var b: Dictionary = buttons[id]
		var jb: int = b["joy_btn"]
		var arr: String = b["arrow"]

		if arr != "" and not _is_rhythm_active():
			if _held_nav_dir == arr:
				_stop_nav_repeat()
			_set_dpad_move_strength(arr, false)

		if jb >= 0:
			_emit_joy_btn(jb, false)
		elif jb == -2:
			_emit_axis(JOY_AXIS_TRIGGER_LEFT, 0.0)

		var act: String = b["extra_action"]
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
			ev.action = move_act
			ev.pressed = pressed
			ev.strength = 1.0 if pressed else 0.0
			Input.parse_input_event(ev)

	func _start_nav_repeat(dir: String):
		_held_nav_dir = dir
		_held_nav_timer = 0.0
		_held_nav_repeating = false

	func _stop_nav_repeat():
		_held_nav_dir = ""
		_held_nav_timer = 0.0
		_held_nav_repeating = false

	func _pulse_nav_echo(dir: String):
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
		Input.parse_input_event(kd)
		var ku := InputEventKey.new()
		ku.keycode = keycode
		ku.physical_keycode = keycode
		ku.pressed = false
		Input.parse_input_event(ku)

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
		var root := get_tree().root
		if _has_visible_subwindow(root):
			return
		# Only auto-restore GUI focus if a Menu Page (PauseScreen, MainMenu, Settings, etc.) is currently visible!
		var pause_node := root.get_node_or_null("PauseScreen")
		if pause_node != null and pause_node.visible:
			var target := _find_page_focus_target(pause_node)
			if target != null:
				target.grab_focus()
				return
		var cur := get_tree().current_scene
		if cur != null:
			var target := _find_page_focus_target(cur)
			if target != null:
				target.grab_focus()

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
		for dir in _owned_move_dirs.keys():
			_set_dpad_move_strength(dir, false)
		for bid in btn_pressed_count.keys():
			if buttons.has(bid):
				var b: Dictionary = buttons[bid]
				if b["joy_btn"] >= 0:
					_emit_joy_btn(b["joy_btn"], false)
				elif b["joy_btn"] == -2:
					_emit_axis(JOY_AXIS_TRIGGER_LEFT, 0.0)
				var act: String = b["extra_action"]
				if act != "" and not (act in ["move_up", "move_down", "move_left", "move_right"]):
					_emit_action(act, false)
		btn_pressed_count.clear()
		finger_btn.clear()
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

	func _emit_joy_btn(button_index: int, is_pressed: bool):
		var ev := InputEventJoypadButton.new()
		ev.device = Utils.TOUCH_INPUT_DEVICE
		ev.button_index = button_index as JoyButton
		ev.pressed = is_pressed
		ev.pressure = 1.0 if is_pressed else 0.0
		Input.parse_input_event(ev)

	func _emit_axis(axis: int, val: float):
		var ev := InputEventJoypadMotion.new()
		ev.device = Utils.TOUCH_INPUT_DEVICE
		ev.axis = axis as JoyAxis
		ev.axis_value = val
		Input.parse_input_event(ev)

	func _emit_action(action_name: String, is_pressed: bool):
		if not InputMap.has_action(action_name):
			return
		if is_pressed:
			Input.action_press(action_name)
		else:
			Input.action_release(action_name)
		var ev := InputEventAction.new()
		ev.action = action_name
		ev.pressed = is_pressed
		ev.strength = 1.0 if is_pressed else 0.0
		Input.parse_input_event(ev)

	func _draw_arrow(center: Vector2, dir: String, s: float, col: Color):
		var pts := PackedVector2Array()
		if dir == "up":
			pts.append(center + Vector2(0.0, -s))
			pts.append(center + Vector2(s * 0.88, s * 0.72))
			pts.append(center + Vector2(-s * 0.88, s * 0.72))
		elif dir == "down":
			pts.append(center + Vector2(0.0, s))
			pts.append(center + Vector2(s * 0.88, -s * 0.72))
			pts.append(center + Vector2(-s * 0.88, -s * 0.72))
		elif dir == "left":
			pts.append(center + Vector2(-s, 0.0))
			pts.append(center + Vector2(s * 0.72, -s * 0.88))
			pts.append(center + Vector2(s * 0.72, s * 0.88))
		elif dir == "right":
			pts.append(center + Vector2(s, 0.0))
			pts.append(center + Vector2(-s * 0.72, -s * 0.88))
			pts.append(center + Vector2(-s * 0.72, s * 0.88))
		if pts.size() == 3:
			draw_colored_polygon(pts, col)

	func _draw():
		var font := ThemeDB.fallback_font
		var a := base_alpha if ui_visible else 0.22

		# Left Analog Stick
		if ui_visible and not dpad_mode and not _is_rhythm_active():
			var home := _get_lstick_home()
			var active := lstick_finger != -1
			var ring_a := minf(a * (1.55 if active else 1.0), 0.90)
			draw_circle(home, 86.0, Color(0.05, 0.06, 0.09, ring_a * 0.65))
			draw_arc(home, 86.0, 0.0, TAU, 48, Color(0.80, 0.86, 0.98, ring_a * 0.85), 2.5, true)
			var chev_col := Color(0.85, 0.90, 1.0, ring_a * 0.45)
			_draw_arrow(home + Vector2(0, -68), "up", 6.5, chev_col)
			_draw_arrow(home + Vector2(0, 68), "down", 6.5, chev_col)
			_draw_arrow(home + Vector2(-68, 0), "left", 6.5, chev_col)
			_draw_arrow(home + Vector2(68, 0), "right", 6.5, chev_col)
			var nub := lstick_current if active else home
			draw_circle(nub, 35.0, Color(0.88, 0.93, 1.0, minf(ring_a * 1.15, 0.92)))
			draw_arc(nub, 35.0, 0.0, TAU, 32, Color(0.20, 0.25, 0.35, ring_a), 2.0, true)

		# Right Mini-Stick
		if ui_visible and not _is_rhythm_active():
			var rhome := _get_rstick_home()
			var ract := rstick_finger != -1
			var ra := minf(a * (1.55 if ract else 0.80), 0.88)
			draw_circle(rhome, 42.0, Color(0.05, 0.06, 0.09, ra * 0.60))
			draw_arc(rhome, 42.0, 0.0, TAU, 36, Color(0.75, 0.80, 0.92, ra * 0.75), 2.0, true)
			var rnub := rstick_current if ract else rhome
			draw_circle(rnub, 19.0, Color(0.80, 0.86, 0.98, ra))
			if font != null and not ract:
				draw_string(font, rhome + Vector2(-18.0, 5.0), "R", HORIZONTAL_ALIGNMENT_CENTER, 36.0, 14, Color(0.10, 0.12, 0.18, ra))

		# Buttons
		for id in buttons.keys():
			var b: Dictionary = buttons[id]
			var pressed: bool = btn_pressed_count.get(id, 0) > 0
			var ba := a
			if id == "toggle_vis" and not ui_visible:
				ba = 0.24
			elif pressed:
				ba = minf(a * 1.85, 0.95)
			var col: Color = b["color"]
			var bg := Color(0.06, 0.07, 0.11, ba * 0.78) if not pressed else Color(col.r * 0.35, col.g * 0.35, col.b * 0.35, ba * 0.90)
			var border := Color(col.r, col.g, col.b, minf(ba * 1.25, 0.98))
			var fg := Color(1.0, 1.0, 1.0, minf(ba * 1.45, 1.0))
			var center: Vector2 = b["center"]
			var arr: String = b["arrow"]

			if b["shape"] == "circle":
				var r: float = b["radius"] * (0.94 if pressed else 1.0)
				draw_circle(center, r, bg)
				draw_arc(center, r, 0.0, TAU, 36, border, 2.6 if not pressed else 3.4, true)
				if arr != "":
					_draw_arrow(center, arr, 12.5, fg)
				elif font != null and b["label"] != "":
					var fsize := 24 if r >= 38.0 else 19
					draw_string(font, center + Vector2(-r, fsize * 0.36), b["label"], HORIZONTAL_ALIGNMENT_CENTER, r * 2.0, fsize, fg)
			else:
				var sz: Vector2 = b["size"] * (0.95 if pressed else 1.0)
				var rect := Rect2(center - sz * 0.5, sz)
				draw_rect(rect, bg, true)
				draw_rect(rect, border, false, 2.2 if not pressed else 3.2)
				if arr != "":
					_draw_arrow(center, arr, 20.0 if sz.y >= 90.0 else 10.0, fg)
				elif font != null and b["label"] != "":
					var fsize := 14 if sz.y <= 38.0 else 18
					draw_string(font, Vector2(rect.position.x, center.y + fsize * 0.36), b["label"], HORIZONTAL_ALIGNMENT_CENTER, sz.x, fsize, fg)
