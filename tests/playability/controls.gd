extends SceneTree

var actions := []
var result := {"mapping": {}, "stuck": {}, "bindings": {}, "zero_strength": [], "deadzones": {}, "empty_slots": []}
var hud

func _initialize():
	call_deferred("_run")

func snapshot():
	var held := []
	for action in actions:
		if Input.is_action_pressed(action):
			if Input.get_action_strength(action) > 0.0001:
				held.append(action)
			elif not action in result.zero_strength:
				result.zero_strength.append(action)
	return held

func _run():
	var file = FileAccess.open("res://bindings.bin", FileAccess.READ)
	file.get_32()
	for _i in range(file.get_32()):
		var key = file.get_buffer(file.get_32()).get_string_from_utf8()
		var value = file.get_buffer(file.get_32())
		if not key.begins_with("input/"):
			continue
		var action = key.trim_prefix("input/")
		var cfg = bytes_to_var_with_objects(value)
		actions.append(action)
		if InputMap.has_action(action):
			InputMap.erase_action(action)
		InputMap.add_action(action, cfg.deadzone)
		result.bindings[action] = []
		result.deadzones[action] = cfg.deadzone
		for event in cfg.events:
			if event == null:
				result.empty_slots.append(action)
				print("Empty slot ", action)
				continue
			InputMap.action_add_event(action, event)
			result.bindings[action].append(event.as_text())
	var layer := CanvasLayer.new()
	root.add_child(layer)
	hud = load("res://TouchOverlay.gd").TouchOverlayControl.new()
	layer.add_child(hud)
	await process_frame
	hud.set_process(false)
	hud.ui_visible = true
	for mode in ["full","explore","rhythm","phone","story","menu","dialogue"]:
		hud.context = mode
		hud._phone_stage = "typing" if mode == "phone" else ""
		hud._rebuild_layout()
		for id in hud.buttons.keys():
			if hud.buttons[id].kind == "utility":
				continue
			var key = mode + "/" + id
			hud._handle_touch_down(8, hud.buttons[id].center)
			Input.flush_buffered_events()
			result.mapping[key] = snapshot()
			hud._handle_touch_up(8)
			Input.flush_buffered_events()
			var pending = snapshot()
			if not pending.is_empty():
				result.stuck[key] = pending
	hud.context = "full"
	hud.movement_style = 1
	hud._rebuild_layout()
	for side in ["left","right"]:
		var origin = hud._get_lstick_home() if side == "left" else hud._get_rstick_home()
		for vector in [Vector2.LEFT, Vector2.UP, Vector2.RIGHT, Vector2.DOWN]:
			var key = side + str(vector)
			hud._handle_touch_down(8, origin)
			hud._handle_touch_drag(8, origin + vector * 110.0)
			Input.flush_buffered_events()
			result.mapping[key] = snapshot()
			hud._handle_touch_up(8)
			Input.flush_buffered_events()
			var pending = snapshot()
			if not pending.is_empty():
				result.stuck[key] = pending
	var out = FileAccess.open(OS.get_cmdline_user_args()[0], FileAccess.WRITE)
	out.store_string(JSON.stringify(result))
	out.close()
	quit()
