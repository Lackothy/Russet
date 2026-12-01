// Modified for Russet: pipelines keep their source wherever the shaders are loaded (RETAIN), not only with them on at start.
package mcopt.metal;

import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PolygonMode;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;
import com.mojang.renderpearl.backend.api.SpvModule;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.SpvcMslResourceBinding;

import static org.lwjgl.util.spvc.Spvc.*;

final class MetalPipeline implements BackendRenderPipeline {
	static final String GPU_COUNT_PATH = gpuCountPath();
	static final boolean GPU_COUNT = GPU_COUNT_PATH != null;

	private static String gpuCountPath() {
		String p = System.getProperty("mcopt.metal.gpuCount");
		return p == null || p.equals("false") ? null : p.isEmpty() || p.equals("true") ? "gpucount.jsonl" : p;
	}

	final long withDepth;
	final long withoutDepth;
	final long depthState;
	final List<BindGroupLayout.UniformDescription> uniforms;
	final boolean cull;
	final boolean wireframe;
	final float depthBiasConstant;
	final float depthBiasSlope;
	final int primitive;
	final String name;
	final int depthCompare;
	final long pulled;
	private final MetalEncoder encoder;
	private boolean closed;
	private final @Nullable CreateInfo info;
	private final @Nullable String vertexMsl, fragmentMsl, pulledMsl, vertexEntry, fragmentEntry;
	private final boolean registryVertex, registryFragment;
	private final int colorTargets;
	private final Map<String, Long> variants = new java.util.HashMap<>();

	private MetalPipeline(MetalEncoder encoder, long withDepth, long withoutDepth, long pulled, long depthState, int depthCompare, CreateInfo info,
		@Nullable Retained retained) {
		this.encoder = encoder;
		this.info = retained != null ? info : null;
		this.vertexMsl = retained != null ? retained.vertex.msl : null;
		this.fragmentMsl = retained != null ? retained.fragment.msl : null;
		this.vertexEntry = retained != null ? retained.vertex.entry : null;
		this.fragmentEntry = retained != null ? retained.fragment.entry : null;
		this.pulledMsl = retained != null ? retained.pulled : null;
		this.registryVertex = retained != null && retained.registryVertex;
		this.registryFragment = retained != null && retained.registryFragment;
		this.colorTargets = info.colorTargetStates().size();
		this.withDepth = withDepth;
		this.withoutDepth = withoutDepth;
		this.pulled = pulled;
		this.depthState = depthState;
		this.depthCompare = depthCompare;
		this.name = info.name();
		this.uniforms = info.uniforms();
		this.cull = info.cull();
		this.wireframe = info.polygonMode() == PolygonMode.WIREFRAME;
		DepthStencilState depth = info.depthStencilState();
		this.depthBiasConstant = depth != null ? depth.depthBiasConstant() : 0;
		this.depthBiasSlope = depth != null ? depth.depthBiasScaleFactor() : 0;
		this.primitive = MetalConst.primitive(info.primitiveTopology());
		int stride = 0, uv = -1, sampler = -1;
		if (info.primitiveTopology() == com.mojang.renderpearl.api.pipeline.PrimitiveTopology.QUADS && !info.vertexBuffers().isEmpty()) {
			stride = info.vertexBuffers().get(0).stride();
			for (CreateInfo.AttribBinding a : info.attribBindings()) {
				if (a.location() == 2 && a.bufferSlot() == info.vertexBuffers().get(0).bufferSlot()) uv = a.offset();
			}
			for (int i = 0; i < info.uniforms().size(); i++) if (info.uniforms().get(i).name().equals("Sampler0")) sampler = i;
		}
		this.tapStride = stride;
		this.tapUv = sampler >= 0 ? uv : -1;
		this.tapSampler = sampler;
	}

	final int tapStride, tapUv, tapSampler;

	private static long compiled, translateNs, libraryNs, stateNs;
	private static long variantsBuilt, variantNs, renderVariants, renderVariantNs, firstStartNs, lastEndNs;
	private static final java.util.List<String> slowRenderVariants = new java.util.ArrayList<>();
	private static final java.util.List<Long> slowRenderVariantNs = new java.util.ArrayList<>();

	static synchronized Map<String, Object> compileStats() {
		Map<String, Object> m = new java.util.LinkedHashMap<>(Map.of("count", compiled, "translateMs", translateNs / 1e6, "libraryMs", libraryNs / 1e6, "stateMs", stateNs / 1e6, "mslCacheHits", mslHits, "mslCacheMismatches", mslMismatches));
		m.put("variants", variantsBuilt);
		m.put("variantMs", variantNs / 1e6);
		m.put("renderThreadVariants", renderVariants);
		m.put("renderThreadVariantMs", renderVariantNs / 1e6);
		m.put("slowRenderThreadVariants", String.join(", ", slowRenderVariants));
		m.put("firstStartNs", firstStartNs);
		m.put("lastEndNs", lastEndNs);
		return m;
	}

	private static synchronized void variantBuilt(String what, long ns) {
		variantsBuilt++;
		variantNs += ns;
		if (!"Render thread".equals(Thread.currentThread().getName())) return;
		renderVariants++;
		renderVariantNs += ns;
		int at = 0;
		while (at < slowRenderVariantNs.size() && slowRenderVariantNs.get(at) >= ns) at++;
		if (at >= 3) return;
		slowRenderVariantNs.add(at, ns);
		slowRenderVariants.add(at, what + String.format(java.util.Locale.ROOT, " %.0f ms", ns / 1e6));
		if (slowRenderVariants.size() > 3) {
			slowRenderVariants.remove(3);
			slowRenderVariantNs.remove(3);
		}
	}

	static @Nullable MetalPipeline compile(MetalEncoder encoder, CreateInfo info) {
		if (MetalShaderRegistry.get(info.name()) == null) return compile(encoder, info, false);
		try {
			MetalPipeline built;
			try {
				built = compile(encoder, info, true);
			} catch (RuntimeException e) {
				if (MetalShaderRegistry.prewarmRunner() == null || !String.valueOf(e.getMessage()).contains("XPC_ERROR_CONNECTION_INTERRUPTED")) throw e;
				built = compile(encoder, info, true);
			}
			mcopt.metal.shade.ShadeRobust.registryBuilt(info.name(), true);
			return built;
		} catch (RuntimeException e) {
			System.out.println("mcopt-metal: registry MSL for " + info.name() + " failed to build, using the game's shaders: " + String.valueOf(e.getMessage()).lines().findFirst().orElse(""));
			mcopt.metal.shade.ShadeRobust.registryBuilt(info.name(), false);
			return compile(encoder, info, false);
		}
	}

	private static @Nullable MetalPipeline compile(MetalEncoder encoder, CreateInfo info, boolean useRegistry) {
		long ctx = encoder.ctx;
		long t0 = System.nanoTime(), t1 = t0, t2 = t0;
		CreateInfo.Shader vertex = shader(info, ShaderType.VERTEX), fragment = shader(info, ShaderType.FRAGMENT);
		long vlib = 0, flib = 0, plib = 0;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			long err = stack.nmalloc(1, 4096);
			Translated v = translate(vertex.module(), info.uniforms().size(), info.primitiveTopology() == com.mojang.renderpearl.api.pipeline.PrimitiveTopology.POINTS);
			Translated f = translate(fragment.module(), info.uniforms().size(), false);
			if (DUMP_DIR != null) dump(info.name(), v, f);
			MetalShaderRegistry.Variant registered = useRegistry ? registered(info) : null;
			if (registered != null) {
				if (mcopt.metal.shade.ShadeRobust.failCompile(info.name())) throw new IllegalStateException(info.name() + ": injected shader build failure (-Dmcopt.shade.dev.failCompile)");
				v = apply(registered.vertex(), registered.vertexEntry(), v, info);
				f = apply(registered.fragment(), registered.fragmentEntry(), f, info);
			}
			if (OVERRIDE_DIR != null) {
				v = override(info.name() + ".vs.metal", v);
				f = override(info.name() + ".fs.metal", f);
			}
			if (UNCACHED) {
				v = new Translated("// " + UNCACHED_NONCE + "\n" + v.msl, v.entry);
				f = new Translated("// " + UNCACHED_NONCE + "\n" + f.msl, f.entry);
			}
			t1 = System.nanoTime();
			vlib = libraryNew(ctx, stack, v.msl, err);
			if (vlib == 0) throw new IllegalStateException(info.name() + " vertex: " + MemoryUtil.memUTF8(err) + "\n" + v.msl);
			flib = libraryNew(ctx, stack, f.msl, err);
			if (flib == 0) throw new IllegalStateException(info.name() + " fragment: " + MemoryUtil.memUTF8(err) + "\n" + f.msl);
			t2 = System.nanoTime();
			long vname = MemoryUtil.memAddress(stack.UTF8(v.entry)), fname = MemoryUtil.memAddress(stack.UTF8(f.entry));
			DepthStencilState depth = info.depthStencilState();
			if (GPU_COUNT) Native.gpuCountLabel(info.name());
			long withDepth = pipelineNewCounted(ctx, vlib, vname, flib, fname, describe(stack, info, true, true), err, 4096);
			if (withDepth == 0) throw new IllegalStateException(info.name() + ": " + MemoryUtil.memUTF8(err));
			long withoutDepth = 0;
			if (depth == null) {
				if (GPU_COUNT) Native.gpuCountLabel(info.name() + " (no depth)");
				withoutDepth = pipelineNewCounted(ctx, vlib, vname, flib, fname, describe(stack, info, false, true), err, 4096);
				if (withoutDepth == 0) throw new IllegalStateException(info.name() + ": " + MemoryUtil.memUTF8(err));
			}
			long pulled = 0;
			int compare = depth == null ? 7 : MetalConst.compare(depth.depthTest());
			long depthState = Native.depthStateNew(ctx, compare, depth != null && depth.writeDepth() ? 1 : 0);
			MetalPipeline pipeline = new MetalPipeline(encoder, withDepth, withoutDepth, pulled, depthState, compare, info,
				RETAIN ? new Retained(v, f, null, registered != null && registered.vertex() != null, registered != null && registered.fragment() != null) : null);
			pipeline.prewarm();
			return pipeline;
		} finally {
			if (vlib != 0) Native.release(vlib);
			if (flib != 0) Native.release(flib);
			if (plib != 0) Native.release(plib);
			long t3 = System.nanoTime();
			synchronized (MetalPipeline.class) {
				compiled++;
				translateNs += t1 - t0;
				libraryNs += t2 - t1;
				stateNs += t3 - t2;
				if (firstStartNs == 0 || t0 < firstStartNs) firstStartNs = t0;
				if (t3 > lastEndNs) lastEndNs = t3;
			}
		}
	}

	private static final @Nullable String DUMP_DIR = System.getProperty("mcopt.metal.dumpMsl");
	private static final @Nullable String OVERRIDE_DIR = System.getProperty("mcopt.metal.overrideMsl");

	static final boolean RETAIN = mcopt.metal.shade.Shade.INSTALLED || Boolean.getBoolean("mcopt.metal.retainMsl");

	private static long libraryNew(long ctx, MemoryStack stack, String msl, long err) {
		if (msl.length() < 16384) return Native.libraryNew(ctx, MemoryUtil.memAddress(stack.UTF8(msl)), err, 4096);
		java.nio.ByteBuffer source = MemoryUtil.memUTF8(msl);
		try {
			return Native.libraryNew(ctx, MemoryUtil.memAddress(source), err, 4096);
		} finally {
			MemoryUtil.memFree(source);
		}
	}

	private record Retained(Translated vertex, Translated fragment, @Nullable String pulled, boolean registryVertex, boolean registryFragment) {
	}

	private static final java.util.Set<String> SKIPPED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	private static MetalShaderRegistry.@Nullable Variant registered(CreateInfo info) {
		MetalShaderRegistry.Variant variant = MetalShaderRegistry.get(info.name());
		if (variant == null) return null;
		for (String required : variant.required()) {
			if (info.uniforms().stream().noneMatch(u -> u.name().equals(required))) {
				if (SKIPPED.add(info.name())) System.out.println("mcopt-metal: registry MSL for " + info.name() + " skipped, the pipeline has no uniform " + required);
				return null;
			}
		}
		return variant;
	}

	private static Translated apply(java.util.function.@Nullable UnaryOperator<String> stage, String entry, Translated current, CreateInfo info) {
		if (stage == null) return current;
		List<String> names = info.uniforms().stream().map(BindGroupLayout.UniformDescription::name).toList();
		return new Translated(MetalShaderRegistry.slotDefines(names) + stage.apply(current.msl), entry);
	}

	private static final boolean UNCACHED = Boolean.getBoolean("mcopt.metal.uncachedMsl");
	private static final long UNCACHED_NONCE = System.nanoTime();

	private static final boolean BUILTIN_MSL = Boolean.parseBoolean(System.getProperty("mcopt.metal.builtinMsl", "true"));
	private static final Map<String, String> SODIUM_TERRAIN = Map.of(
		"sodium:pipeline/solid_terrain", "",
		"sodium:pipeline/cutout_terrain", "#define ALPHA_CUTOUT 0.5\n",
		"sodium:pipeline/translucent_terrain", "#define ALPHA_CUTOUT 0.01\n");

	private static String resource(String name) {
		try (InputStream in = MetalPipeline.class.getResourceAsStream("/mcopt/metal/msl/" + name)) {
			return new String(Objects.requireNonNull(in, name).readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static String fileName(String pipelineName) {
		return pipelineName.replaceAll("[^A-Za-z0-9._-]", "_");
	}

	private static final Map<String, java.util.List<Integer>> DUMPED = new java.util.HashMap<>();

	private static synchronized void dump(String name, Translated v, Translated f) {
		java.util.List<Integer> seen = DUMPED.computeIfAbsent(name, k -> new java.util.ArrayList<>());
		int hash = (v.msl + "\u0000" + f.msl).hashCode(), k = seen.indexOf(hash);
		if (k < 0) {
			seen.add(hash);
			k = seen.size() - 1;
		}
		String file = fileName(name) + (k == 0 ? "" : "~" + k);
		try {
			Files.createDirectories(Path.of(DUMP_DIR));
			Files.writeString(Path.of(DUMP_DIR, file + ".vs.metal"), v.msl);
			Files.writeString(Path.of(DUMP_DIR, file + ".fs.metal"), f.msl);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static Translated override(String name, Translated generated) {
		Path file = Path.of(OVERRIDE_DIR, fileName(name));
		if (!Files.exists(file)) return generated;
		try {
			System.out.println("mcopt-metal: using " + file);
			return new Translated(Files.readString(file), generated.entry);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static CreateInfo.Shader shader(CreateInfo info, ShaderType type) {
		return info.shaders().stream().filter(s -> s.module().type() == type).findFirst()
			.orElseThrow(() -> new IllegalStateException(info.name() + " has no " + type + " shader"));
	}

	private static long describe(MemoryStack stack, CreateInfo info, boolean hasDepth, boolean vertexInput) {
		return describe(stack, info, hasDepth, vertexInput, null);
	}

	private static long describe(MemoryStack stack, CreateInfo info, boolean hasDepth, boolean vertexInput, int @Nullable [] colorFormats) {
		IntBuffer d = stack.mallocInt(5 + info.vertexBuffers().size() * 3 + info.attribBindings().size() * 4 + info.colorTargetStates().size() * 9);
		List<CreateInfo.VertexBuffer> buffers = vertexInput ? info.vertexBuffers() : List.of();
		List<CreateInfo.AttribBinding> attributes = vertexInput ? info.attribBindings() : List.of();
		d.put(buffers.size());
		for (CreateInfo.VertexBuffer vb : buffers) d.put(MetalConst.VERTEX_BUFFER_BASE + vb.bufferSlot()).put(vb.stride()).put(vb.stepRate());
		d.put(attributes.size());
		for (CreateInfo.AttribBinding a : attributes) {
			d.put(a.location()).put(MetalConst.VERTEX_BUFFER_BASE + a.bufferSlot()).put(a.offset()).put(MetalConst.vertexFormat(a.format()));
		}
		d.put(info.colorTargetStates().size());
		int target = 0;
		for (@Nullable ColorTargetState c : info.colorTargetStates()) {
			int index = target++;
			if (c == null) {
				d.put(new int[9]);
				continue;
			}
			int mask = (c.writeRed() ? 8 : 0) | (c.writeGreen() ? 4 : 0) | (c.writeBlue() ? 2 : 0) | (c.writeAlpha() ? 1 : 0);
			d.put(colorFormats != null ? colorFormats[index] : MetalConst.pixelFormat(c.format())).put(mask);
			if (c.blendFunction().isPresent()) {
				var b = c.blendFunction().get();
				d.put(1).put(MetalConst.blendFactor(b.color().sourceFactor())).put(MetalConst.blendFactor(b.color().destFactor())).put(MetalConst.blendOp(b.color().op()))
					.put(MetalConst.blendFactor(b.alpha().sourceFactor())).put(MetalConst.blendFactor(b.alpha().destFactor())).put(MetalConst.blendOp(b.alpha().op()));
			} else {
				d.put(new int[] {0, 1, 0, 0, 1, 0, 0});
			}
		}
		d.put(hasDepth ? MetalConst.pixelFormat(com.mojang.renderpearl.api.GpuFormat.D32_FLOAT) : 0);
		d.put(MetalConst.topologyClass(info.primitiveTopology()));
		return MemoryUtil.memAddress(d.flip());
	}

	private record Translated(String msl, String entry) {
	}

	private static final String MSL_MODE = System.getProperty("mcopt.startup.mslCache", "false");
	private static final boolean MSL_CACHE = MSL_MODE.equals("true") || MSL_MODE.equals("verify");
	static int mslMismatches;
	private static final java.nio.file.Path MSL_DIR = MSL_CACHE ? (System.getProperty("mcopt.startup.mslCacheDir") != null
		? java.nio.file.Path.of(System.getProperty("mcopt.startup.mslCacheDir"))
		: net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("mcopt-cache").resolve("msl")) : null;
	private static final String MSL_KEY_SALT = MSL_CACHE ? mslSalt() : null;

	private static String mslSalt() {
		try (java.io.InputStream in = MetalPipeline.class.getResourceAsStream("MetalPipeline.class")) {
			byte[] code = in.readAllBytes();
			return "mcopt-msl-1|" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(code))
				+ "|" + org.lwjgl.Version.getVersion();
		} catch (Exception e) {
			throw new IllegalStateException("mslCache salt", e);
		}
	}
	static int mslHits, mslMisses;

	private static Translated translate(SpvModule module, int uniformCount, boolean pointSize) {
		if (!MSL_CACHE) return translateNow(module, uniformCount, pointSize);
		String key;
		try {
			java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
			md.update(MSL_KEY_SALT.getBytes(java.nio.charset.StandardCharsets.UTF_8));
			md.update((byte) module.type().ordinal());
			md.update((byte) (pointSize ? 1 : 0));
			md.update(java.nio.ByteBuffer.allocate(4).putInt(uniformCount).array());
			md.update(module.spv().duplicate());
			key = java.util.HexFormat.of().formatHex(md.digest());
		} catch (java.security.NoSuchAlgorithmException e) {
			return translateNow(module, uniformCount, pointSize);
		}
		java.nio.file.Path file = MSL_DIR.resolve(key);
		try {
			String text = java.nio.file.Files.readString(file);
			int nl = text.indexOf('\n');
			if (nl > 0) {
				mslHits++;
				Translated hit = new Translated(text.substring(nl + 1), text.substring(0, nl));
				if (MSL_MODE.equals("verify") && !hit.equals(translateNow(module, uniformCount, pointSize))) mslMismatches++;
				return hit;
			}
		} catch (java.io.IOException missing) {
		}
		Translated t = translateNow(module, uniformCount, pointSize);
		mslMisses++;
		try {
			java.nio.file.Files.createDirectories(MSL_DIR);
			java.nio.file.Path tmp = java.nio.file.Files.createTempFile(MSL_DIR, key, ".tmp");
			java.nio.file.Files.writeString(tmp, t.entry + "\n" + t.msl);
			java.nio.file.Files.move(tmp, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (java.io.IOException e) {
		}
		return t;
	}

	private static Translated translateNow(SpvModule module, int uniformCount, boolean pointSize) {
		boolean vertex = module.type() == ShaderType.VERTEX;
		int model = vertex ? Spv.SpvExecutionModelVertex : Spv.SpvExecutionModelFragment;
		IntBuffer spirv = module.spv().asIntBuffer();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer out = stack.callocPointer(1);
			check(0, spvc_context_create(out), "context");
			long context = out.get(0);
			try {
				check(context, spvc_context_parse_spirv(context, spirv, spirv.remaining(), out), "parse");
				long ir = out.get(0);
				check(context, spvc_context_create_compiler(context, SPVC_BACKEND_MSL, ir, SPVC_CAPTURE_MODE_TAKE_OWNERSHIP, out), "compiler");
				long compiler = out.get(0);
				check(context, spvc_compiler_create_compiler_options(compiler, out), "options");
				long options = out.get(0);
				spvc_compiler_options_set_uint(options, SPVC_COMPILER_OPTION_MSL_VERSION, 30000);
				spvc_compiler_options_set_uint(options, SPVC_COMPILER_OPTION_MSL_PLATFORM, SPVC_MSL_PLATFORM_MACOS);
				spvc_compiler_options_set_bool(options, SPVC_COMPILER_OPTION_MSL_TEXTURE_BUFFER_NATIVE, true);
				if (vertex) {
					spvc_compiler_options_set_bool(options, SPVC_COMPILER_OPTION_FLIP_VERTEX_Y, true);
					spvc_compiler_options_set_bool(options, SPVC_COMPILER_OPTION_MSL_ENABLE_POINT_SIZE_BUILTIN, pointSize);
				}
				check(context, spvc_compiler_install_compiler_options(compiler, options), "install options");
				for (int i = 0; i < uniformCount; i++) bind(stack, compiler, model, 0, i, i);
				bind(stack, compiler, model, SPVC_MSL_PUSH_CONSTANT_DESC_SET, SPVC_MSL_PUSH_CONSTANT_BINDING, MetalConst.PUSH_CONSTANTS_INDEX);
				check(context, spvc_compiler_compile(compiler, out), "compile");
				String msl = MemoryUtil.memUTF8(out.get(0));
				return new Translated(msl, spvc_compiler_get_cleansed_entry_point_name(compiler, "main", model));
			} finally {
				spvc_context_destroy(context);
			}
		}
	}

	private static void bind(MemoryStack stack, long compiler, int model, int set, int binding, int slot) {
		SpvcMslResourceBinding b = SpvcMslResourceBinding.calloc(stack);
		spvc_msl_resource_binding_init(b);
		b.stage(model).desc_set(set).binding(binding).msl_buffer(slot).msl_texture(slot).msl_sampler(slot);
		spvc_compiler_msl_add_resource_binding(compiler, b);
	}

	private static void check(long context, int result, String step) {
		if (result != 0) {
			throw new IllegalStateException("SPIRV-Cross " + step + " failed: " + (context != 0 ? spvc_context_get_last_error_string(context) : result));
		}
	}

	long variant(int[] colorFormats, boolean depth, boolean pulled) {
		if (this.info == null) throw new IllegalStateException("MetalPipeline.variant needs -Dmcopt.shade=true or -Dmcopt.metal.retainMsl=true");
		if (colorFormats.length != this.info.colorTargetStates().size()) {
			throw new IllegalArgumentException(this.name + " has " + this.info.colorTargetStates().size() + " color targets, not " + colorFormats.length);
		}
		if (pulled && this.pulledMsl == null) return 0;
		MetalShaderRegistry.FormatAdapter canon = MetalShaderRegistry.formatAdapter();
		if (canon != null) colorFormats = canon.canonical(this.name, colorFormats);
		String key = java.util.Arrays.toString(colorFormats) + (depth ? "+d" : "") + (pulled ? "+p" : "");
		synchronized (this) {
			if (this.closed) throw new IllegalStateException(this.name + " is closed");
			Long cached = this.variants.get(key);
			if (cached != null) return cached;
		}
		long t0 = System.nanoTime(), ctx = this.encoder.ctx, vlib = 0, flib = 0, pso;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			long err = stack.nmalloc(1, 4096);
			String vsrc = pulled ? this.pulledMsl : this.vertexMsl, fsrc = this.fragmentMsl;
			MetalShaderRegistry.FormatAdapter adapter = MetalShaderRegistry.formatAdapter();
			if (adapter != null) {
				vsrc = adapter.vertex(this.name, vsrc, this.registryVertex || pulled, colorFormats);
				fsrc = adapter.fragment(this.name, fsrc, this.registryFragment, colorFormats);
			}
			vlib = libraryNew(ctx, stack, vsrc, err);
			if (vlib == 0) throw new IllegalStateException(this.name + " variant vertex: " + MemoryUtil.memUTF8(err));
			flib = libraryNew(ctx, stack, fsrc, err);
			if (flib == 0) throw new IllegalStateException(this.name + " variant fragment: " + MemoryUtil.memUTF8(err));
			long vname = MemoryUtil.memAddress(stack.UTF8(this.vertexEntry)), fname = MemoryUtil.memAddress(stack.UTF8(this.fragmentEntry));
			pso = pipelineNewCounted(ctx, vlib, vname, flib, fname, describe(stack, this.info, depth, !pulled, MetalHooks.pixelFormats(colorFormats)), err, 4096);
			if (pso == 0) throw new IllegalStateException(this.name + " variant " + key + ": " + MemoryUtil.memUTF8(err));
		} finally {
			if (vlib != 0) Native.release(vlib);
			if (flib != 0) Native.release(flib);
		}
		variantBuilt(this.name + " " + key, System.nanoTime() - t0);
		synchronized (this) {
			Long stored = this.closed ? null : this.variants.putIfAbsent(key, pso);
			if (this.closed || stored != null) Native.release(pso);
			if (this.closed) throw new IllegalStateException(this.name + " is closed");
			return stored != null ? stored : pso;
		}
	}

	long state(int @Nullable [] formats, boolean depth) {
		long own = depth ? this.withDepth : this.withoutDepth;
		if (formats == null || this.info == null || formats.length != this.colorTargets) return own;
		try {
			return this.variant(formats, depth, false);
		} catch (RuntimeException e) {
			if (FAILED_VARIANTS.add(this.name)) System.out.println("mcopt-metal: no " + java.util.Arrays.toString(formats) + " variant of " + this.name + ": " + firstLine(e));
			return own;
		}
	}

	long pulledState(int @Nullable [] formats) {
		if (formats == null || this.info == null || formats.length != this.colorTargets) return this.pulled;
		try {
			long v = this.variant(formats, true, true);
			return v != 0 ? v : this.pulled;
		} catch (RuntimeException e) {
			if (FAILED_VARIANTS.add(this.name + "+p")) System.out.println("mcopt-metal: no pulled variant of " + this.name + ": " + firstLine(e));
			return this.pulled;
		}
	}

	private static final java.util.Set<String> FAILED_VARIANTS = java.util.concurrent.ConcurrentHashMap.newKeySet();

	private static String firstLine(RuntimeException e) {
		return String.valueOf(e.getMessage()).lines().findFirst().orElse("");
	}

	private void prewarm() {
		int[][] sets = MetalShaderRegistry.prewarmFormats(this.name);
		if (sets == null || this.info == null) return;
		for (ColorTargetState c : this.info.colorTargetStates()) {
			if (c == null || MetalConst.pixelFormat(c.format()) != 70) return;
		}
		MetalShaderRegistry.PrewarmRunner runner = MetalShaderRegistry.prewarmRunner();
		if (runner != null) {
			this.prewarm(sets, runner);
			return;
		}
		for (int[] formats : sets) {
			if (formats == null || formats.length != this.colorTargets) continue;
			this.state(formats, true);
			if (this.withoutDepth != 0) this.state(formats, false);
			if (this.pulled != 0) this.pulledState(formats);
		}
	}

	private void prewarm(int[][] sets, MetalShaderRegistry.PrewarmRunner runner) {
		List<Runnable> builds = new java.util.ArrayList<>(), again = new java.util.ArrayList<>();
		for (int[] formats : sets) {
			if (formats == null || formats.length != this.colorTargets) continue;
			builds.add(() -> this.variant(formats, true, false));
			again.add(() -> this.state(formats, true));
			if (this.withoutDepth != 0) {
				builds.add(() -> this.variant(formats, false, false));
				again.add(() -> this.state(formats, false));
			}
			if (this.pulled != 0) {
				builds.add(() -> this.variant(formats, true, true));
				again.add(() -> this.pulledState(formats));
			}
		}
		for (int failed : runner.runAll(builds)) again.get(failed).run();
	}

	@Override
	public boolean isClosed() {
		return this.closed;
	}

	@Override
	public void close() {
		if (!this.closed) {
			this.closed = true;
			this.encoder.releaseLater(this.withDepth);
			if (this.withoutDepth != 0) this.encoder.releaseLater(this.withoutDepth);
			if (this.pulled != 0) this.encoder.releaseLater(this.pulled);
			this.encoder.releaseLater(this.depthState);
			synchronized (this) {
				for (long pso : this.variants.values()) this.encoder.releaseLater(pso);
				this.variants.clear();
			}
		}
	}

	private static long pipelineNewCounted(long ctx, long vlib, long vname, long flib, long fname, long desc, long err, int errLength) {
		if (FrameLog.ON) FrameLog.op(FrameLog.PIPELINES, 1);
		return Native.pipelineNew(ctx, vlib, vname, flib, fname, desc, err, errLength);
	}
}
