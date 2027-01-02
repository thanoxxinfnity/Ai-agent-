class_name RealAir
extends Node3D
## Light, sky with moving clouds, haze and rain for Godot 4 (Mobile and Forward+). One line gives a whole mood, and no mood burns out or drowns in one colour:
##   RealAir.light(self, "day")      # "morning" "day" "overcast" "dusk" "storm" "night"
## It returns the Environment; its meta "sun" is the DirectionalLight3D. far: how far one can see (metres). RealAir.rain(camera) lets it rain.

const MOODS := {   # sun angle, sun colour, sun power, sky above, horizon, fill, clouds 0..1, cloud colour
	"day": [Vector3(-52, 38, 0), Color(1, 0.96, 0.88), 1.5, Color(0.2, 0.4, 0.7), Color(0.68, 0.79, 0.9), 0.8, 0.45, Color(1, 1, 1)],
	"morning": [Vector3(-24, 60, 0), Color(1, 0.86, 0.68), 1.45, Color(0.3, 0.46, 0.7), Color(0.88, 0.8, 0.72), 0.75, 0.5, Color(1, 0.93, 0.86)],
	"overcast": [Vector3(-60, 20, 0), Color(0.92, 0.95, 1), 0.7, Color(0.5, 0.56, 0.62), Color(0.74, 0.77, 0.8), 1.0, 0.85, Color(0.82, 0.85, 0.88)],
	"dusk": [Vector3(-13, -58, 0), Color(1, 0.72, 0.48), 1.35, Color(0.2, 0.27, 0.47), Color(0.86, 0.64, 0.5), 0.72, 0.55, Color(1, 0.72, 0.56)],
	"storm": [Vector3(-55, 25, 0), Color(0.75, 0.84, 0.95), 0.45, Color(0.16, 0.19, 0.23), Color(0.36, 0.41, 0.45), 1.05, 1.0, Color(0.34, 0.37, 0.41)],
	"night": [Vector3(-48, 30, 0), Color(0.62, 0.74, 1), 0.34, Color(0.015, 0.025, 0.07), Color(0.08, 0.11, 0.19), 2.2, 0.4, Color(0.13, 0.16, 0.25)]}

static func light(parent: Node, mood := "day", far := 420.0) -> Environment:
	var k: Array = MOODS.get(mood, MOODS.day); var sun := DirectionalLight3D.new(); sun.rotation_degrees = k[0]; sun.light_color = k[1]; sun.light_energy = k[2] * (0.7 if RenderingServer.get_current_rendering_method() == "gl_compatibility" else 1.0); sun.shadow_enabled = true
	sun.directional_shadow_mode = DirectionalLight3D.SHADOW_PARALLEL_2_SPLITS; sun.directional_shadow_max_distance = 110; sun.shadow_blur = 1.2; parent.add_child(sun)
	var n := FastNoiseLite.new(); n.frequency = 0.012; n.fractal_octaves = 5; var t := NoiseTexture2D.new(); t.width = 256; t.height = 256; t.seamless = true; t.noise = n; t.generate_mipmaps = true
	var m := ShaderMaterial.new(); m.shader = Shader.new(); m.shader.code = SKY; m.set_shader_parameter("noise", t); m.set_shader_parameter("top", k[3]); m.set_shader_parameter("low", k[4]); m.set_shader_parameter("cover", k[6]); m.set_shader_parameter("cloud", k[7]); m.set_shader_parameter("stars", 1.0 if mood == "night" else 0.0)
	var e := Environment.new(); var sky := Sky.new(); sky.sky_material = m; sky.process_mode = Sky.PROCESS_MODE_QUALITY; sky.radiance_size = Sky.RADIANCE_SIZE_128; e.sky = sky; e.background_mode = Environment.BG_SKY
	var grey := (k[4] as Color).get_luminance() * 1.25; e.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; e.ambient_light_color = (k[4] as Color).lerp(Color(grey, grey, grey), 0.6); e.ambient_light_energy = k[5]; e.ambient_light_sky_contribution = 0.2
	e.tonemap_mode = Environment.TONE_MAPPER_ACES; e.tonemap_exposure = 1.0; e.tonemap_white = 6.0
	e.fog_enabled = true; e.fog_mode = Environment.FOG_MODE_DEPTH; e.fog_light_color = k[4]; e.fog_depth_begin = far * 0.15; e.fog_depth_end = far * 1.6; e.fog_depth_curve = 0.9; e.fog_density = 0.9; e.fog_sky_affect = 0.0
	e.glow_enabled = true; e.glow_intensity = 0.35; e.glow_bloom = 0.02; e.glow_hdr_threshold = 1.2; e.adjustment_enabled = true; e.adjustment_contrast = 1.06; e.adjustment_saturation = 1.05
	var w := WorldEnvironment.new(); w.environment = e; parent.add_child(w); e.set_meta("sun", sun); return e

## a sound in the world, from res://sounds: RealAir.play(self, "roar_big", 6.0, 0.9)
static func play(at: Node3D, what: String, db := 0.0, pitch := 1.0, far := 90.0) -> void:
	var f := "res://sounds/%s.ogg" % what; if not ResourceLoader.exists(f) or not at.is_inside_tree(): return
	var p := AudioStreamPlayer3D.new(); p.stream = load(f); p.volume_db = db; p.pitch_scale = pitch * randf_range(0.94, 1.06); p.unit_size = 12; p.max_distance = far; at.add_child(p); p.finished.connect(p.queue_free); p.play()
## the air of a place, or music, over and over: air_jungle, air_town, air_rain, music_calm, music_danger. Keep it, to fade: create_tween().tween_property(it, "volume_db", -60, 2)
static func air(parent: Node, what: String, db := -8.0) -> AudioStreamPlayer:
	var p := AudioStreamPlayer.new(); var f := "res://sounds/%s.ogg" % what; if ResourceLoader.exists(f): var s: AudioStreamOggVorbis = load(f); s.loop = true; p.stream = s; p.autoplay = true
	p.volume_db = db; parent.add_child(p); return p

## rain around the camera
static func rain(cam: Camera3D, drops := 900) -> GPUParticles3D:
	var p := GPUParticles3D.new(); p.amount = drops; p.lifetime = 0.9; p.preprocess = 1.0; p.local_coords = false; p.visibility_aabb = AABB(Vector3(-30, -30, -30), Vector3(60, 60, 60))
	var q := ParticleProcessMaterial.new(); q.emission_shape = ParticleProcessMaterial.EMISSION_SHAPE_BOX; q.emission_box_extents = Vector3(16, 1, 16); q.direction = Vector3(0.08, -1, 0); q.spread = 1.5; q.initial_velocity_min = 22; q.initial_velocity_max = 27; q.gravity = Vector3.ZERO; p.process_material = q
	var m := BoxMesh.new(); m.size = Vector3(0.012, 0.6, 0.012); var s := StandardMaterial3D.new(); s.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; s.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA; s.albedo_color = Color(0.75, 0.82, 0.9, 0.28); m.material = s; p.draw_pass_1 = m
	p.position = Vector3(0, 11, 0); var hold := Node3D.new(); cam.add_child(hold); hold.add_child(p); var r := RemoteTransform3D.new(); r.update_rotation = false; hold.top_level = true; cam.add_child(r); r.remote_path = r.get_path_to(hold); return p

const SKY := """
shader_type sky;
uniform sampler2D noise : repeat_enable, filter_linear_mipmap;
uniform vec3 top : source_color; uniform vec3 low : source_color; uniform vec3 cloud : source_color; uniform float cover = 0.5; uniform float stars = 0.0;
void sky() {
	float h = EYEDIR.y; vec3 c = mix(low, top, pow(clamp(h, 0.0, 1.0), 0.5)); if (h < 0.0) c = low * mix(1.0, 0.55, clamp(-h * 3.0, 0.0, 1.0));
	float s = LIGHT0_ENABLED ? max(dot(EYEDIR, LIGHT0_DIRECTION), 0.0) : 0.0;
	if (stars > 0.5 && h > 0.0) { vec2 g = EYEDIR.xz / (h + 0.4) * 90.0; vec2 f = fract(g) - 0.5; float r = fract(sin(dot(floor(g), vec2(12.9, 78.2))) * 43758.5); c += step(0.985, r) * smoothstep(0.16, 0.0, length(f)) * vec3(0.9, 0.95, 1.0); }
	if (!AT_CUBEMAP_PASS) c += LIGHT0_COLOR * (smoothstep(0.9994, 0.9998, s) * 6.0 + pow(s, 60.0) * 0.22) * LIGHT0_ENERGY;
	if (h > 0.015) {
		vec2 p = EYEDIR.xz / (h + 0.12) * 0.16; float t = TIME * 0.0012; float d = texture(noise, p + t).r * 0.65 + texture(noise, p * 2.7 - t * 1.6).r * 0.35; float e = 0.72 - cover * 0.42;
		float a = smoothstep(e, e + 0.2, d) * smoothstep(0.015, 0.16, h); float thick = smoothstep(e + 0.05, e + 0.4, d); vec3 k = cloud * mix(1.0, 0.68, thick) + LIGHT0_COLOR * pow(s, 8.0) * 0.25; c = mix(c, k, a * 0.92);
	}
	COLOR = c;
}
"""

## leaves and grass from a picture with holes: the same in every renderer, no shine
static func leaf(t: Texture2D, tint := Color(0.9, 0.82, 0.78)) -> ShaderMaterial:
	var m := ShaderMaterial.new(); m.shader = Shader.new(); m.shader.code = "shader_type spatial;\nrender_mode cull_disabled, specular_disabled;\nuniform sampler2D t : source_color, filter_linear_mipmap_anisotropic;\nuniform vec3 tint : source_color;\nvoid fragment() { vec4 c = texture(t, UV); if (c.a < 0.3) discard; ALBEDO = c.rgb * tint; ROUGHNESS = 1.0; }"
	m.set_shader_parameter("t", t); m.set_shader_parameter("tint", tint); return m

## colours worked out in a shader: the Compatibility renderer wants them in another form, without this its ground is nearly black
static func even(code: String) -> String:
	var r := RegEx.create_from_string("ALBEDO = ([^;]*);")
	return r.sub(code, "\n#if CURRENT_RENDERER == RENDERER_COMPATIBILITY\nALBEDO = pow($1, vec3(0.4545));\n#else\nALBEDO = $1;\n#endif\n", true)
