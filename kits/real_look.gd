class_name RealLook
# Realistic looks made in code for Godot 4. Everything works in the Mobile renderer; what needs Forward+ is asked for only there.

static func forward_plus() -> bool:
	return RenderingServer.get_current_rendering_method() == "forward_plus"

# 1 noise colour, 2 normal map, 3 roughness map, 4 occlusion in the crevices
static func surface(dark: Color, light: Color, freq := 0.02, bump := 6.0, rough := Vector2(0.75, 1.0), tile := Vector3(0.25, 0.25, 0.25), sd := 1) -> StandardMaterial3D:
	var n := FastNoiseLite.new()
	n.seed = sd
	n.frequency = freq
	n.fractal_octaves = 5
	var ramp := func(a: Color, b: Color, from := 0.0, to := 1.0) -> NoiseTexture2D:
		var g := Gradient.new()
		g.offsets = PackedFloat32Array([from, to])
		g.colors = PackedColorArray([a, b])
		var t := NoiseTexture2D.new()
		t.width = 256; t.height = 256; t.seamless = true; t.noise = n; t.color_ramp = g; t.generate_mipmaps = true
		return t
	var nm := NoiseTexture2D.new()
	nm.width = 256; nm.height = 256; nm.seamless = true; nm.noise = n; nm.as_normal_map = true; nm.bump_strength = bump; nm.generate_mipmaps = true
	var m := StandardMaterial3D.new()
	m.albedo_texture = ramp.call(dark, light)
	m.normal_enabled = true
	m.normal_texture = nm
	m.roughness_texture = ramp.call(Color(rough.y, rough.y, rough.y), Color(rough.x, rough.x, rough.x))
	m.ao_enabled = true
	m.ao_light_affect = 0.4
	m.ao_texture = ramp.call(Color(0.35, 0.35, 0.35), Color.WHITE, 0.2, 0.45)
	m.uv1_triplanar = true
	m.uv1_scale = tile
	return m

# only polished things mirror
static func chrome() -> StandardMaterial3D:
	var m := StandardMaterial3D.new()
	m.metallic = 1.0
	m.roughness = 0.08
	return m

# 5 soft sun shadows
static func sun(parent: Node, angle := Vector3(-45, -120, 0)) -> DirectionalLight3D:
	var l := DirectionalLight3D.new()
	l.rotation_degrees = angle
	l.light_color = Color(1.0, 0.9, 0.75)
	l.light_energy = 1.1
	l.light_angular_distance = 0.8
	l.shadow_enabled = true
	l.shadow_blur = 1.5
	l.directional_shadow_max_distance = 80.0
	parent.add_child(l)
	return l

# 6 thin cloth and leaves let the sun through
static func thin(m: StandardMaterial3D, glow := Color(0.9, 0.35, 0.15)) -> StandardMaterial3D:
	m.cull_mode = BaseMaterial3D.CULL_DISABLED
	m.backlight_enabled = true
	m.backlight = glow
	return m

# 9 Fresnel light along the edges
static func rim(m: StandardMaterial3D, amount := 0.4) -> StandardMaterial3D:
	m.rim_enabled = true
	m.rim = amount
	m.rim_tint = 0.3
	return m

# fire, sparks and lamps: brighter than white, so 11 bloom picks them up
static func glowing(c: Color, energy := 5.0) -> StandardMaterial3D:
	var m := StandardMaterial3D.new()
	m.albedo_color = Color.BLACK
	m.emission_enabled = true
	m.emission = c
	m.emission_energy_multiplier = energy
	return m

# 4 more occlusion (Forward+), 10 fog, 11 bloom, 12 ACES
static func world(parent: Node, fog := Color(0.85, 0.7, 0.55), ground := 0.0) -> WorldEnvironment:
	var sky := Sky.new()
	sky.sky_material = ProceduralSkyMaterial.new()
	var e := Environment.new()
	e.background_mode = Environment.BG_SKY
	e.sky = sky
	e.ambient_light_source = Environment.AMBIENT_SOURCE_SKY
	e.tonemap_mode = Environment.TONE_MAPPER_ACES
	e.tonemap_white = 6.0
	e.glow_enabled = true
	e.glow_intensity = 0.6
	e.glow_bloom = 0.0
	e.glow_hdr_threshold = 1.2
	e.fog_enabled = true
	e.fog_light_color = fog
	e.fog_density = 0.006
	e.fog_sun_scatter = 0.25
	e.fog_sky_affect = 0.3   # else the sky, and all chrome that mirrors it, turns into plain fog
	e.fog_height = ground
	e.fog_height_density = 0.12
	if forward_plus():
		e.ssao_enabled = true
		e.volumetric_fog_enabled = true
		e.volumetric_fog_density = 0.02
		e.volumetric_fog_albedo = fog
	var w := WorldEnvironment.new()
	w.environment = e
	parent.add_child(w)
	return w

const WATER := "shader_type spatial;
render_mode cull_disabled;
uniform sampler2D mirror : source_color, filter_linear, repeat_disable;
uniform sampler2D waves : hint_normal, filter_linear_mipmap, repeat_enable;
uniform vec3 deep : source_color = vec3(0.03, 0.2, 0.23);
varying vec3 at;
void vertex() { at = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz; }
void fragment() {
	vec2 w = (texture(waves, at.xz * 0.08 + TIME * 0.02).xy + texture(waves, at.zx * 0.13 - TIME * 0.015).xy) - 1.0;
	vec3 up = normalize((VIEW_MATRIX * vec4(w.x * 0.35, 1.0, w.y * 0.35, 0.0)).xyz);
	float f = 0.04 + 0.96 * pow(1.0 - clamp(dot(up, VIEW), 0.0, 1.0), 4.0);
	vec3 seen = texture(mirror, vec2(SCREEN_UV.x, 1.0 - SCREEN_UV.y) + w * 0.03).rgb;
	NORMAL = up; ALBEDO = deep * (1.0 - f); EMISSION = seen * f; ROUGHNESS = 0.05; SPECULAR = 0.6; ALPHA = mix(0.55, 1.0, f);
}"
const BED := "shader_type spatial;
render_mode blend_add, unshaded, shadows_disabled;
uniform float level = 0.0;
uniform vec3 tint : source_color = vec3(0.6, 0.9, 0.85);
varying vec3 at;
void vertex() { at = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz; }
float cau(vec2 p) {
	vec2 i = p; float c = 1.0;
	for (int n = 0; n < 5; n++) { float t = TIME * 0.5 * (1.0 - 3.5 / float(n + 1)); i = p + vec2(cos(t - i.x) + sin(t + i.y), sin(t - i.y) + cos(t + i.x)); c += 1.0 / length(vec2(p.x / (sin(i.x + t) * 200.0), p.y / (cos(i.y + t) * 200.0))); }
	return pow(abs(1.17 - pow(c / 5.0, 1.4)), 8.0);
}
void fragment() { float d = level - at.y; ALBEDO = tint; ALPHA = d > 0.0 ? min(cau(mod(at.xz * 1.3, 6.28318) - 250.0), 1.0) * 0.5 * smoothstep(0.0, 0.25, d) * exp(-d * 0.5) : 0.0; }"

# 7 a flat lake that mirrors the scene: a second camera under the surface. It does not see layer 20: the water is on it, and the ground must be put there too (ground.layers = 1 << 19), or the lake bed hides the mirror picture.
static func water(parent: Node3D, mesh: Mesh, level: float, cam: Camera3D, quality := 0.5) -> MeshInstance3D:
	var view := SubViewport.new()
	view.size = Vector2i(cam.get_viewport().get_visible_rect().size * quality)
	view.render_target_update_mode = SubViewport.UPDATE_ALWAYS
	var eye := Camera3D.new()
	eye.fov = cam.fov
	eye.near = cam.near
	eye.cull_mask = 0xFFFFF & ~(1 << 19)
	view.add_child(eye)
	parent.add_child(view)
	var n := FastNoiseLite.new()
	n.frequency = 0.02
	var nt := NoiseTexture2D.new()
	nt.width = 256; nt.height = 256; nt.seamless = true; nt.noise = n; nt.as_normal_map = true; nt.bump_strength = 6.0
	var sh := Shader.new()
	sh.code = WATER
	var m := ShaderMaterial.new()
	m.shader = sh
	m.set_shader_parameter("mirror", view.get_texture())
	m.set_shader_parameter("waves", nt)
	var o := MeshInstance3D.new()
	o.mesh = mesh
	o.material_override = m
	o.layers = 1 << 19
	o.position.y = level
	parent.add_child(o)
	parent.get_tree().process_frame.connect(func() -> void:
		if not is_instance_valid(cam) or not is_instance_valid(eye): return
		var t := cam.global_transform
		var p := t.origin
		p.y = 2.0 * level - p.y
		var fwd := -t.basis.z
		var up := t.basis.y
		eye.global_position = p
		eye.look_at(p + Vector3(fwd.x, -fwd.y, fwd.z), Vector3(-up.x, up.y, -up.z)))
	return o

# 8 moving light on the lake bed: a second pass over the ground's own material
static func caustics(ground: StandardMaterial3D, level: float) -> void:
	var sh := Shader.new()
	sh.code = BED
	var m := ShaderMaterial.new()
	m.shader = sh
	m.set_shader_parameter("level", level)
	ground.next_pass = m
