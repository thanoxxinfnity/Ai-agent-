class_name RealRoad
# Ten looks for rides, roads and mountains in Godot 4, made in code. Goes with real_look.gd (RealLook). Mobile, Compatibility and Forward+.

# 1 displacement: real hills and stones in the mesh, not painted ones. flat_half keeps a strip along z level for the road. Returns [mesh, collision shape]
static func displaced(size: Vector2, cells: int, height: float, freq := 0.02, flat_half := 0.0, sd := 1) -> Array:
	var n := FastNoiseLite.new()
	n.seed = sd; n.frequency = freq; n.fractal_octaves = 6; n.fractal_type = FastNoiseLite.FRACTAL_RIDGED
	var st := SurfaceTool.new()
	st.begin(Mesh.PRIMITIVE_TRIANGLES)
	for j in cells + 1:
		for i in cells + 1:
			var x := (float(i) / cells - 0.5) * size.x
			var z := (float(j) / cells - 0.5) * size.y
			var free := smoothstep(flat_half, flat_half + size.x * 0.25, absf(x)) if flat_half > 0.0 else 1.0
			st.set_uv(Vector2(x, z) * 0.1)
			st.add_vertex(Vector3(x, (n.get_noise_2d(x, z) * 0.5 + 0.5) * height * free, z))
	for j in cells:
		for i in cells:
			var a := j * (cells + 1) + i
			for k: int in [a, a + 1, a + cells + 1, a + 1, a + cells + 2, a + cells + 1]: st.add_index(k)
	st.generate_normals()
	st.generate_tangents()
	var m := st.commit()
	return [m, m.create_trimesh_shape()]

# 2 car paint: colour below, a second glossy coat above
static func paint(c: Color) -> StandardMaterial3D:
	var m := StandardMaterial3D.new()
	m.albedo_color = c
	m.metallic = 0.35; m.roughness = 0.45
	m.clearcoat_enabled = true; m.clearcoat = 1.0; m.clearcoat_roughness = 0.04
	return m

# 3 the dark patch under a car, on top of the sun's shadow: it never floats. Put it on the ground under the car, a little larger than the car
static func contact(parent: Node3D, size: Vector2, strength := 0.75) -> MeshInstance3D:
	var g := Gradient.new()
	g.offsets = PackedFloat32Array([0.0, 0.45, 1.0])
	g.colors = PackedColorArray([Color(0, 0, 0, strength), Color(0, 0, 0, strength * 0.75), Color(0, 0, 0, 0)])
	var t := GradientTexture2D.new()
	t.gradient = g; t.fill = GradientTexture2D.FILL_RADIAL; t.fill_from = Vector2(0.5, 0.5); t.fill_to = Vector2(1.0, 0.5)
	var m := StandardMaterial3D.new()
	m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	m.albedo_texture = t; m.render_priority = 1
	var p := PlaneMesh.new()
	p.size = size
	var o := MeshInstance3D.new()
	o.mesh = p; o.material_override = m; o.position.y = 0.04; o.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	parent.add_child(o)
	return o

# 4 the sky lights the scene: an .hdr or .exr picture (CC0 ones exist), or without a file a dusk made in code
static func sky(w: WorldEnvironment, file := "", energy := 1.0) -> void:
	var s := Sky.new()
	if file != "" and ResourceLoader.exists(file):
		var p := PanoramaSkyMaterial.new()
		p.panorama = load(file); p.energy_multiplier = energy
		s.sky_material = p
	else:
		var d := ProceduralSkyMaterial.new()
		d.sky_top_color = Color(0.05, 0.09, 0.22); d.sky_horizon_color = Color(0.95, 0.48, 0.25); d.sky_curve = 0.12
		d.ground_bottom_color = Color(0.03, 0.03, 0.05); d.ground_horizon_color = Color(0.5, 0.3, 0.22)
		d.energy_multiplier = energy
		s.sky_material = d
	w.environment.background_mode = Environment.BG_SKY
	w.environment.sky = s
	w.environment.ambient_light_source = Environment.AMBIENT_SOURCE_SKY
	w.environment.reflected_light_source = Environment.REFLECTION_SOURCE_SKY

const WET := "shader_type spatial;
render_mode shadows_disabled;
uniform sampler2D mirror : source_color, filter_linear, repeat_disable;
uniform sampler2D spots : filter_linear_mipmap, repeat_enable;
uniform float wet = 0.6;
uniform float rain = 1.0;
varying vec3 at;
void vertex() { at = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz; }
vec2 ring(vec2 p) {
	vec2 c = floor(p); float h = fract(sin(dot(c, vec2(127.1, 311.7))) * 43758.5);
	vec2 d = fract(p) - 0.5 - (vec2(h, fract(h * 7.3)) - 0.5) * 0.5; float r = length(d), t = fract(TIME * 0.9 + h);
	return d / max(r, 0.001) * sin((r - t * 0.45) * 60.0) * smoothstep(0.06, 0.0, abs(r - t * 0.45)) * (1.0 - t);
}
void fragment() {
	float s = texture(spots, at.xz * 0.05).r * 0.7 + texture(spots, at.zx * 0.19).r * 0.3;
	float pool = smoothstep(1.0 - wet, 1.12 - wet, s);
	vec2 w = (ring(at.xz * 2.2) + ring(at.zx * 3.1 + 5.0)) * rain * pool * 0.012 + (texture(spots, at.xz * 0.9).rg - 0.5) * (1.0 - pool) * 0.05;
	vec3 up = normalize((VIEW_MATRIX * vec4(0.0, 1.0, 0.0, 0.0)).xyz);
	float f = 0.04 + 0.96 * pow(1.0 - clamp(dot(up, VIEW), 0.0, 1.0), 4.0);
	NORMAL = up; ALBEDO = vec3(0.01); ROUGHNESS = 0.06; SPECULAR = 0.6;
	EMISSION = texture(mirror, vec2(SCREEN_UV.x, 1.0 - SCREEN_UV.y) + w).rgb * mix(0.25, 1.0, pool);
	ALPHA = clamp(mix(0.12, 0.45, pool) + f * mix(0.35, 0.9, pool), 0.0, 1.0);
}"

# 5 and 6 a wet road: a thin film over the road's own material, dull where it is dry, a mirror in the puddles, rings of rain in them.
# Call it after RealLook.world and sky. The mirror camera does not see layer 20. road must be flat; put its ground on layer 20 too (road.layers = 1 << 19)
static func wet_road(parent: Node3D, size: Vector2, level: float, cam: Camera3D, wet := 0.6, rain := 1.0, quality := 0.5) -> MeshInstance3D:
	var view := SubViewport.new()
	view.size = Vector2i(cam.get_viewport().get_visible_rect().size * quality)
	view.render_target_update_mode = SubViewport.UPDATE_ALWAYS
	var eye := Camera3D.new()
	eye.fov = cam.fov; eye.near = cam.near; eye.far = 120.0
	eye.cull_mask = 0xFFFFF & ~(1 << 19)
	var seen := cam.get_world_3d().environment
	if seen:                                 # the mirror picture is graded once, in the main picture, not twice
		seen = seen.duplicate()
		seen.adjustment_enabled = false; seen.glow_enabled = false; seen.tonemap_mode = Environment.TONE_MAPPER_LINEAR
		eye.environment = seen
	view.add_child(eye)
	parent.add_child(view)
	var n := FastNoiseLite.new()
	n.frequency = 0.012; n.fractal_octaves = 3
	var nt := NoiseTexture2D.new()
	nt.width = 256; nt.height = 256; nt.seamless = true; nt.noise = n; nt.generate_mipmaps = true
	var sh := Shader.new()
	sh.code = WET
	var m := ShaderMaterial.new()
	m.shader = sh
	m.set_shader_parameter("mirror", view.get_texture())
	m.set_shader_parameter("spots", nt)
	m.set_shader_parameter("wet", wet)
	m.set_shader_parameter("rain", rain)
	var p := PlaneMesh.new()
	p.size = size
	var o := MeshInstance3D.new()
	o.mesh = p; o.material_override = m; o.layers = 1 << 19; o.position.y = level + 0.02
	parent.add_child(o)
	parent.get_tree().process_frame.connect(func() -> void:
		if not is_instance_valid(cam) or not is_instance_valid(eye) or not eye.is_inside_tree(): return
		var t := cam.global_transform
		var at := t.origin
		at.y = 2.0 * level - at.y
		var fwd := -t.basis.z
		var up := t.basis.y
		eye.fov = cam.fov
		eye.global_position = at
		eye.look_at(at + Vector3(fwd.x, -fwd.y, fwd.z), Vector3(-up.x, up.y, -up.z)))
	return o

# 7 water thrown up by a tyre: one for each wheel, as a child of the car, at the place where the tyre meets the road (-z is forward).
# Every frame: spray.emitting = on_ground and speed > 4.0 ; spray.speed_scale = clampf(speed / 15.0, 0.6, 1.6)
static func spray(car: Node3D, at: Vector3, amount := 60) -> CPUParticles3D:
	var g := Gradient.new()
	g.colors = PackedColorArray([Color(1, 1, 1, 0.55), Color(1, 1, 1, 0)])
	var t := GradientTexture2D.new()
	t.width = 32; t.height = 32; t.gradient = g; t.fill = GradientTexture2D.FILL_RADIAL; t.fill_from = Vector2(0.5, 0.5); t.fill_to = Vector2(1.0, 0.5)
	var m := StandardMaterial3D.new()
	m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA; m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	m.albedo_texture = t; m.vertex_color_use_as_albedo = true; m.billboard_mode = BaseMaterial3D.BILLBOARD_PARTICLES
	var q := QuadMesh.new()
	q.size = Vector2(0.16, 0.16); q.material = m
	var c := Curve.new()
	c.add_point(Vector2(0, 0.35)); c.add_point(Vector2(1, 1.6))
	c.max_value = 2.0
	var fade := Gradient.new()
	fade.colors = PackedColorArray([Color(0.8, 0.86, 0.95, 0.9), Color(0.8, 0.86, 0.95, 0.0)])
	var p := CPUParticles3D.new()
	p.mesh = q; p.amount = amount; p.lifetime = 0.7; p.local_coords = false
	p.emission_shape = CPUParticles3D.EMISSION_SHAPE_BOX; p.emission_box_extents = Vector3(0.14, 0.02, 0.1)
	p.direction = Vector3(signf(at.x) * 0.35, 0.8, 1.0); p.spread = 18.0
	p.initial_velocity_min = 2.5; p.initial_velocity_max = 5.5; p.gravity = Vector3(0, -9.0, 0)
	p.scale_amount_min = 0.5; p.scale_amount_max = 1.3; p.scale_amount_curve = c; p.color_ramp = fade
	p.position = at
	car.add_child(p)
	return p

const BEAM := "shader_type spatial;
render_mode unshaded, blend_add, cull_disabled, depth_draw_never, shadows_disabled;
uniform vec3 tint : source_color = vec3(1.0, 0.86, 0.62);
uniform float power = 0.2;
uniform float len = 14.0;
varying float along;
void vertex() { along = clamp(0.5 - VERTEX.y / len, 0.0, 1.0); }
void fragment() {
	float edge = pow(abs(dot(normalize(NORMAL), VIEW)), 2.2);
	float a = edge * pow(1.0 - along, 1.8) * power;
	ALBEDO = tint; ALPHA = a;
}"

# 8 a headlight whose beam can be seen in the haze: a real light, and a cone of lit air. In Forward+ the light also shines through the volumetric fog
static func headlight(car: Node3D, at: Vector3, length := 14.0, tint := Color(1.0, 0.86, 0.62), haze := 0.2) -> SpotLight3D:
	var l := SpotLight3D.new()
	l.position = at; l.rotation_degrees.x = -4.0
	l.light_color = tint; l.light_energy = 14.0; l.spot_range = length * 2.5; l.spot_angle = 26.0; l.spot_attenuation = 0.8
	l.light_volumetric_fog_energy = 3.0
	car.add_child(l)
	var c := CylinderMesh.new()
	c.top_radius = 0.09; c.bottom_radius = length * 0.2; c.height = length; c.cap_top = false; c.cap_bottom = false; c.radial_segments = 32; c.rings = 6
	var sh := Shader.new()
	sh.code = BEAM
	var m := ShaderMaterial.new()
	m.shader = sh
	m.set_shader_parameter("tint", tint)
	m.set_shader_parameter("power", haze)
	m.set_shader_parameter("len", length)
	var o := MeshInstance3D.new()
	o.mesh = c; o.material_override = m; o.rotation_degrees.x = 90.0; o.position.z = -length * 0.5
	o.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	l.add_child(o)
	return l

# 9 the background goes soft, the car stays sharp (Mobile and Forward+ only; Compatibility ignores it). For pictures, menus and replays; while driving keep it very light. Every frame of a moving camera: call it again with the new distance
static func focus(cam: Camera3D, distance: float, blur := 0.08) -> void:
	var a := cam.attributes as CameraAttributesPractical
	if a == null:
		a = CameraAttributesPractical.new()
		cam.attributes = a
	a.dof_blur_far_enabled = blur > 0.0
	a.dof_blur_far_distance = distance * 1.6
	a.dof_blur_far_transition = distance * 2.0
	a.dof_blur_amount = blur

# 10 film colours: shadows go cold, lights go warm, a little more contrast
static func grade(w: WorldEnvironment, cold := Color(0.0, 0.015, 0.055), warm := Color(1.0, 0.95, 0.84)) -> void:
	var g := Gradient.new()
	g.offsets = PackedFloat32Array([0.0, 0.5, 1.0])
	g.colors = PackedColorArray([cold, Color(0.49, 0.5, 0.515), warm])
	var t := GradientTexture1D.new()
	t.gradient = g
	w.environment.adjustment_enabled = true
	w.environment.adjustment_contrast = 1.08
	w.environment.adjustment_saturation = 1.08
	w.environment.adjustment_color_correction = t
