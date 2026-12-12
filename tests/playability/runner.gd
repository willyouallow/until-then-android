extends SceneTree

# The project is empty. Mount the disposable pack without starting game autoloads.
func _initialize():
	var args := OS.get_cmdline_user_args()
	if not ProjectSettings.load_resource_pack(args[0], false):
		quit(2)
		return
	var directory = load("res://data/SceneDirectory.gd")
	var result := {"routes": [], "dependencies": {}, "bindings": {}}
	for campaign in ["scene_directory", "scene_directory_red_velvet"]:
		var path = "res://assets/databases/" + campaign + ".json"
		var data = JSON.parse_string(FileAccess.get_file_as_string(path))
		var scenes = directory.new(data)
		for chapter in data.chapters:
			for item in chapter.scenes:
				var key = item.key
				result.routes.append([key, scenes.get_scene_path(key), scenes.get_next_scene_key_of(key)])
	for path in FileAccess.get_file_as_string(args[1]).split("\n", false):
		result.dependencies[path] = Array(ResourceLoader.get_dependencies(path))
	var out := FileAccess.open(args[2], FileAccess.WRITE)
	out.store_string(JSON.stringify(result))
	out.close()
	print("Routes ", result.routes.size(), ", resources ", result.dependencies.size())
	quit()
