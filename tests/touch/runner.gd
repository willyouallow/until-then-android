extends SceneTree

var checks := 0
var hud
var game
var utils
var focus_manager
var service

class KeyRecorder extends Node:
	var keys := []
	var joys := []
	func _init():
		process_mode = Node.PROCESS_MODE_ALWAYS
	func _input(event):
		if event is InputEventKey:
			keys.append(event)
		if event is InputEventJoypadButton:
			joys.append(event)

class CutsceneHint extends Control:
	var enabled := true

class AnimationHint extends Control:
	var active := false

class ActiveSpeech extends RefCounted:
	var dlg_text = "synthetic line"

class HiddenSpeech extends RefCounted:
	var next = false

class SpeechFixture extends Node:
	var _state = ActiveSpeech.new()

class TypingState extends RefCounted:
	func _next():
		return null

class SendState extends RefCounted:
	var type_str = "test"
	var compose_mode = false

class PhoneFixture extends Control:
	var state = TypingState.new()

class HandlerFixture extends Node:
	var enabled = true
	var _last_active


func _initialize():
	call_deferred("_run")

func check(condition: bool, message: String):
	checks += 1
	if not condition:
		printerr("FAIL: " + message)
		quit(1)
		assert(condition, message)

func layout(mode: String):
	hud.context = mode
	hud._rebuild_layout()

func _run():
	game = root.get_node("Game")
	utils = root.get_node("Utils")
	focus_manager = root.get_node("FocusManager")
	service = root.get_node("Service")
	root.size = Vector2i(1280,720)
	for action in ["move_left", "move_right", "move_up", "move_down", "c_move_left", "c_move_right", "c_move_up", "c_move_down", "k_interact", "skip_text", "interact"]:
		if not InputMap.has_action(action): InputMap.add_action(action)
	for direction in ["left", "down", "up", "right"]:
		var action = "rhythm_" + direction
		InputMap.add_action(action)
		var key := InputEventKey.new()
		key.device = -1
		key.physical_keycode = {"left": KEY_D, "down": KEY_F, "up": KEY_J, "right": KEY_K}[direction]
		InputMap.action_add_event(action, key)
	var script = load("res://TouchOverlay.gd")
	check(script != null and script.can_instantiate(), "Overlay compiles in Godot")
	var layer := CanvasLayer.new()
	root.add_child(layer)
	hud = script.TouchOverlayControl.new()
	layer.add_child(hud)
	await process_frame
	hud.set_process(false)
	check(hud._clamp_center(Vector2(-20, 900), Vector2(30, 40), Vector2(1200, 680)) == Vector2(30, 680), "Control centers stay inside the safe area")
	check(hud._clamp_center(Vector2(50, 50), Vector2(80, 90), Vector2(20, 10)) == Vector2(50, 50), "Oversized groups keep a valid clamp interval")
	check(hud._clamp_center(Vector2(150, -30), Vector2(80, 90), Vector2(20, 10)) == Vector2(80, 10), "Oversized groups stay within the reversed bounds")
	var recorder := KeyRecorder.new()
	root.add_child(recorder)
	for pair in [[{}, "story"], [{"explore": true}, "explore"], [{"minigame": true}, "full"], [{"rhythm": true}, "rhythm"], [{"phone": true}, "phone"], [{"dialogue": true, "explore": true}, "dialogue"], [{"menu": true, "rhythm": true}, "menu"]]:
		check(hud._select_context(pair[0]) == pair[1], "Adaptive context priority " + pair[1])
	hud.layout_profile = 1
	check(hud._select_context({"dialogue": true}) == "full", "Manual full layout")
	check(hud._select_context({"menu": true}) == "menu", "Pause/menu wins over manual layout")
	check(hud._select_context({"cutscene": true}) == "cutscene", "Cutscene skip wins over a manual gamepad layout")
	hud.layout_profile = 2
	check(hud._select_context({}) == "rhythm", "Manual rhythm layout")
	hud.layout_profile = 0
	var embedded_menu := Control.new()
	root.add_child(embedded_menu)
	hud._menu_nodes = [embedded_menu]
	check(hud._menu_active(), "Main menu embedded in a gameplay scene is detected")
	hud._cache_dirty = false
	hud._cached_scene = current_scene
	hud._refresh_context()
	check(hud.context == "menu" and not hud.buttons.has("d_left") and not hud.buttons.has("primary"), "Embedded menu does not intercept settings with walking controls")
	embedded_menu.hide()
	check(not hud._menu_active(), "Hidden main menu does not suppress gameplay controls")
	hud._menu_nodes.clear()
	embedded_menu.queue_free()
	var cutscene_hint := CutsceneHint.new()
	root.add_child(cutscene_hint)
	var animation_hint := AnimationHint.new()
	root.add_child(animation_hint)
	hud._skip_nodes = [cutscene_hint, animation_hint]
	check(hud._active_skip_action() == "ui_cancel", "Enabled intro exposes the native cancel command")
	hud._skip_action = hud._active_skip_action()
	layout("cutscene")
	check(hud.buttons.has("cutscene_skip") and not hud.buttons.has("primary"), "Intro has a skip button instead of an ineffective Next button")
	check(not hud.buttons.has("pause"), "Unpausable cutscene does not offer a dead pause button")
	hud.ui_visible = false
	hud._rebuild_layout()
	check(hud.buttons.has("cutscene_skip"), "Intro skip remains reachable with gameplay controls hidden")
	var skip_pos: Vector2 = hud.buttons.cutscene_skip.center
	check(hud._handle_touch_down(41, skip_pos), "Intro skip accepts a real touch target")
	Input.flush_buffered_events()
	check(not recorder.joys.is_empty() and recorder.joys.back().button_index == JOY_BUTTON_B and recorder.joys.back().pressed, "SkipHint receives a real B press, not an ignored InputEventAction")
	hud._handle_touch_up(41)
	Input.flush_buffered_events()
	check(not recorder.joys.back().pressed, "Intro B is released after the tap")
	cutscene_hint.enabled = false
	check(hud._active_skip_action().is_empty(), "Disabled cutscene skip is respected")
	animation_hint.active = true
	check(hud._active_skip_action() == "skip", "Animation skip uses its own native action")
	cutscene_hint.enabled = true
	cutscene_hint.hide()
	check(hud._active_skip_action() == "skip", "Hidden cutscene cannot steal animation input")
	animation_hint.hide()
	check(hud._active_skip_action().is_empty(), "Hidden hints leave no skip target")
	hud._skip_nodes.clear()
	hud._skip_action = ""
	hud.ui_visible = true
	cutscene_hint.queue_free()
	animation_hint.queue_free()
	layout("explore")
	check(hud.buttons.has("d_left") and hud.buttons.has("d_right") and not hud.buttons.has("d_up"), "Horizontal walking rocker")
	check(hud.buttons.has("primary") and not hud.buttons.has("btn_x"), "Single contextual action")
	hud.vertical_movement = true
	hud._rebuild_layout()
	check(hud.buttons.has("d_up") and hud.buttons.has("d_down"), "Vertical scenes keep four directions")
	hud.vertical_movement = false
	layout("dialogue")
	check(not hud.buttons.has("primary") and not hud.buttons.has("d_left"), "Dialogue leaves native bubbles and choices clear")
	hud.show_next = true
	hud._rebuild_layout()
	check(hud.buttons.has("primary"), "Optional Next button")
	hud.show_next = false
	layout("phone")
	check(not hud.buttons.has("d_left") and not hud.buttons.has("primary"), "Phone has no movement overlay while idle")
	hud._phone_stage = "typing"
	hud._rebuild_layout()
	check(hud.buttons.primary.kind == "typing", "Contextual typing action")
	hud._press_button("primary")
	Input.flush_buffered_events()
	check(Input.is_action_pressed("k_interact"), "Hold to type")
	check(not Input.is_action_pressed("ui_accept"), "Typing cannot auto-send through ui_accept")
	hud._release_button("primary")
	Input.flush_buffered_events()
	check(not Input.is_action_pressed("k_interact"), "Typing releases")
	check(recorder.keys.size() >= 2, "PreType receives real key press/release events")
	layout("rhythm")
	for direction in ["left", "down", "up", "right"]:
		hud._press_button("r_" + direction)
		Input.flush_buffered_events()
		check(Input.is_action_pressed("rhythm_" + direction), "Rhythm key press " + direction)
		hud._release_button("r_" + direction)
		Input.flush_buffered_events()
		check(not Input.is_action_pressed("rhythm_" + direction), "Rhythm key release " + direction)
	check(Input.get_connected_joypads().is_empty(), "Synthetic touch never registers a physical gamepad")
	layout("explore")
	var left: Vector2 = hud.buttons.d_left.center
	check(hud._handle_touch_down(1, left), "First thumb")
	check(hud._handle_touch_down(2, left), "Second thumb on same button")
	Input.flush_buffered_events()
	check(Input.is_action_pressed("move_left"), "Movement held")
	hud._handle_touch_up(1)
	check(Input.is_action_pressed("move_left"), "One of two fingers keeps button held")
	hud._handle_touch_up(2)
	Input.flush_buffered_events()
	check(not Input.is_action_pressed("move_left"), "Last finger releases movement")
	hud._handle_touch_down(3, left)
	hud._handle_touch_drag(3, Vector2(640,360))
	Input.flush_buffered_events()
	check(not Input.is_action_pressed("move_left"), "Dragging off releases")
	hud._handle_touch_drag(3, left)
	Input.flush_buffered_events()
	check(Input.is_action_pressed("move_left"), "Dragging back re-enters movement")
	hud._consumed_fingers[3] = true
	layout("dialogue")
	Input.flush_buffered_events()
	check(not Input.is_action_pressed("move_left"), "Context change releases held controls")
	check(hud._handle_touch_up(3), "Release remains owned after layout change")
	layout("explore")
	hud._handle_touch_down(4, hud.buttons.d_right.center)
	hud._consumed_fingers[4] = true
	hud._set_controller_connected(true)
	Input.flush_buffered_events()
	check(not hud.visible and hud.buttons.is_empty(), "Gamepad removes entire overlay and toolbar")
	check(not Input.is_action_pressed("move_right"), "Gamepad hotplug releases touch movement")
	check(not hud._is_point_on_overlay(left), "Hidden overlay has no hit areas")
	hud._set_controller_connected(false)
	check(hud.visible and not hud.buttons.is_empty(), "Disconnect restores controls")
	check(hud._handle_touch_up(4), "Hotplug does not leak old touch release")
	hud.movement_style = 1
	layout("full")
	hud.lstick_finger = 5
	hud.lstick_origin = hud._get_lstick_home()
	hud._update_lstick(hud.lstick_origin + Vector2(70,0))
	hud._notification(Control.NOTIFICATION_APPLICATION_FOCUS_OUT)
	Input.flush_buffered_events()
	check(hud.lstick_finger == -1 and hud.lstick_vec == Vector2.ZERO, "Focus loss releases stick")
	hud.movement_style = 0
	for dimensions in [Vector2i(800,480), Vector2i(1280,720), Vector2i(1920,720)]:
		root.size = dimensions
		await process_frame
		for scale_factor in [0.75,1.0,1.4]:
			hud.control_scale = scale_factor
			for mode in ["explore","full","rhythm","phone"]:
				layout(mode)
				for button in hud.buttons.values():
					var rect := Rect2(button.center - button.size / 2, button.size)
					check(hud.safe_rect.grow(1).encloses(rect), "Controls stay inside safe viewport: " + mode)
	root.size = Vector2i(1280,720)
	await process_frame
	hud.control_scale = 1.0
	layout("explore")
	var normal: Vector2 = hud.buttons.primary.center
	hud.left_handed = true
	hud._rebuild_layout()
	check(hud.buttons.primary.center.x < hud.vp_size.x * 0.5 and normal.x > hud.vp_size.x * 0.5, "Left-handed primary action")
	hud.left_handed = false
	hud.base_alpha = 0.27
	hud.control_scale = 1.15
	hud.positions = {"explore/action": Vector2(0.8,0.7)}
	hud._save_prefs()
	hud.base_alpha = 0.8
	hud.control_scale = 0.8
	hud.positions.clear()
	hud._load_prefs()
	check(is_equal_approx(hud.base_alpha, 0.27) and is_equal_approx(hud.control_scale, 1.15), "Preferences survive reload")
	check(hud.positions.get("explore/action") == Vector2(0.8,0.7), "Normalized positions survive reload")
	var cfg := ConfigFile.new()
	cfg.set_value("touch", "opacity_idx", 2)
	cfg.set_value("touch", "dpad_mode", false)
	cfg.save(hud.CFG_PATH)
	hud._load_prefs()
	check(is_equal_approx(hud.base_alpha,0.24) and hud.movement_style == 1, "Old opacity/stick preferences migrate")
	cfg.set_value("touch", "opacity", "invalid")
	cfg.set_value("touch", "scale", 9.0)
	cfg.set_value("touch", "positions", {"bad": "invalid", "explore/action": Vector2(9,-9)})
	cfg.save(hud.CFG_PATH)
	hud._load_prefs()
	check(is_equal_approx(hud.base_alpha,0.48) and is_equal_approx(hud.control_scale,1.4), "Malformed preferences use bounded defaults")
	check(hud.positions["explore/action"] == Vector2(1,0), "Stored positions are clamped")
	hud.positions.clear()
	hud.control_scale = 1.0
	hud.movement_style = 0
	layout("explore")
	game.paused = false
	hud._open_settings()
	check(game.paused and hud._panel.visible, "Settings pause gameplay")
	hud._start_edit()
	var before: Vector2 = hud._group_bounds("action").get_center()
	hud._begin_drag(6, before, "primary")
	hud._drag_group(before - Vector2(120,50))
	check(hud.positions.has("explore/action"), "Editor moves action group")
	hud._end_edit(false)
	check(not hud.positions.has("explore/action"), "Cancel restores previous positions")
	hud._close_settings()
	check(not game.paused and not hud._modal_active, "Closing settings resumes previously running game")
	game.paused = true
	hud._open_settings()
	hud._set_controller_connected(true)
	check(game.paused and not hud._modal_active and not hud.visible, "Hotplug closes settings without resuming paused game")
	hud._set_controller_connected(false)
	game.paused = false
	var speech := SpeechFixture.new()
	root.add_child(speech)
	hud._speech_nodes = [speech]
	check(hud._dialogue_active(), "Active speech state detected")
	speech._state = HiddenSpeech.new()
	check(not hud._dialogue_active(), "Old hidden speech is not mistaken for active dialogue")
	# Exercise the state protocol, not just the pure context priority table.
	var handler := HandlerFixture.new()
	root.add_child(handler)
	service.registry["InteractiveAreaHandler"] = handler
	var phone := PhoneFixture.new()
	phone.position = Vector2(260,120)
	phone.size = Vector2(380,150)
	root.add_child(phone)
	hud._typing_nodes = [phone]
	hud._speech_nodes = []
	hud._thought_nodes = []
	hud._walkers = []
	hud._minigames = []
	hud._rhythm_nodes = []
	hud._cached_scene = current_scene
	hud._cache_dirty = false
	utils.is_phone_active = true
	hud._refresh_context()
	check(hud.context == "phone" and hud._phone_stage == "typing", "Actual phone state selects typing layout")
	check(hud.buttons.has("phone_direct"), "Typing field supports direct touch")
	hud._press_button("primary")
	hud._press_button("phone_direct")
	hud._release_button("primary")
	Input.flush_buffered_events()
	check(Input.is_action_pressed("k_interact"), "Typing with two different touch targets keeps remaining owner")
	hud._release_button("phone_direct")
	Input.flush_buffered_events()
	check(not Input.is_action_pressed("k_interact"), "Last typing target releases action")
	check(hud._handle_touch_down(8, phone.get_global_rect().get_center()), "Direct phone typing tap")
	Input.flush_buffered_events()
	check(Input.is_action_pressed("k_interact") and not Input.is_action_pressed("ui_accept"), "Direct typing cannot send")
	phone.state = SendState.new()
	hud._refresh_context()
	Input.flush_buffered_events()
	check(hud._phone_stage == "send" and not Input.is_action_pressed("k_interact"), "Ready-to-send transition releases held typing")
	check(not Input.is_action_pressed("ui_accept"), "Ready-to-send waits for a new tap")
	hud._handle_touch_up(8)
	hud._press_button("primary")
	Input.flush_buffered_events()
	check(Input.is_action_pressed("ui_accept"), "Explicit Send button")
	hud._release_button("primary")
	utils.is_phone_active = false
	speech._state = ActiveSpeech.new()
	hud._speech_nodes = [speech]
	focus_manager.stack = ["main"]
	hud._refresh_context()
	check(hud.context == "explore", "Background speech does not disable walking")
	focus_manager.stack = ["dialogue", "main"]
	hud._refresh_context()
	check(hud.context == "dialogue", "Focused dialogue hides walking")
	focus_manager.stack = ["main"]
	hud._refresh_context()
	hud._press_button("primary")
	Input.flush_buffered_events()
	check(Input.is_action_pressed("interact"), "Contextual action independent of controller rebinding")
	hud._release_button("primary")
	check(not Input.is_action_pressed("interact"), "Contextual interaction releases")
	phone.queue_free()
	handler.queue_free()
	speech.queue_free()
	# Dispatch through Godot's real input pipeline, including modal ownership.
	layout("explore")
	var touch := InputEventScreenTouch.new()
	touch.index = 9
	touch.position = hud.buttons.settings.center
	touch.pressed = true
	Input.parse_input_event(touch)
	Input.flush_buffered_events()
	check(hud._modal_active and hud._panel.visible, "Settings icon opens through real touch event")
	touch = touch.duplicate()
	touch.pressed = false
	Input.parse_input_event(touch)
	Input.flush_buffered_events()
	check(not hud._consumed_fingers.has(9), "Opening finger releases inside modal without getting stuck")
	hud._close_settings()
	hud.queue_free()
	await process_frame
	print("TOUCH TESTS PASSED: ", checks, " assertions; runtime ", Engine.get_version_info().string)
	quit()
