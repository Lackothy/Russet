// Modified for Russet: mc_profile_note (the per-encoder GPU profile names the shaders' passes).
// Shared between mcmetal.m (the backend), mcterrain.m (terrain culling) and mcprobe.m (the debug visibility probe).
#import <Metal/Metal.h>

typedef struct {
	id<MTLDevice> device;
	id<MTLCommandQueue> queue;
	id<MTLLibrary> builtins;
	id<MTLRenderPipelineState> present;
	id<MTLSamplerState> presentSampler;
	NSMutableDictionary<NSNumber *, id<MTLRenderPipelineState>> *clearPipelines;
	id<MTLDepthStencilState> depthWrite, depthKeep;
	id<MTLBuffer> fanIndices;
} Ctx;

#define MAX_COLORS 8

typedef struct {
	Ctx *ctx;
	id<MTLCommandBuffer> cmd;
	id<MTLBlitCommandEncoder> blit;
	id<MTLRenderCommandEncoder> render;
	id<MTLTexture> colors[MAX_COLORS];
	id<MTLTexture> depth;
	int colorCount;
	int width, height;
	unsigned dead;
	id<MTLBuffer> indexBuffer;
	MTLIndexType indexType;
	int indexSize;
	MTLPrimitiveType primitive;
	id<MTLCounterSampleBuffer> samples;
	int sampleCount;
	id sampleEnc[512];
	char sampleKind[512];
	char sampleInfo[512][48];
	int renderGroup;
	id<MTLCommandBuffer> pre;
	id<MTLBlitCommandEncoder> preBlit;
	id<MTLComputeCommandEncoder> preCompute;
	unsigned renderSerial;
	MTLRenderPassDescriptor *cpuPassDesc;
	int cpuPassColors, cpuPassSampled;
	id<MTLCommandBuffer> cpuNext;
	dispatch_semaphore_t cpuNextReady;
	int cpuNextPending;
	int tlDepthCleared, tlDepthWritten;
	float tlDepthClearValue;
} Enc;

id<MTLCommandBuffer> mc_pre(Enc *enc);
id<MTLComputeCommandEncoder> mc_pre_compute(Enc *enc);
id<MTLComputeCommandEncoder> mc_profiled_compute(Enc *enc, id<MTLCommandBuffer> c, MTLDispatchType type);
id<MTLBlitCommandEncoder> mc_profiled_blit(Enc *enc, id<MTLCommandBuffer> c);
// Russet: names the profile group just opened after encoder e (kind 'S' a shader pass, 'D' a shadow cascade; info after the label).
void mc_profile_note(Enc *enc, id e, char kind, const char *info);
// Russet: render pass rp samples into the profile's next group while a submit is profiled (1 if so).
int mc_profile_rp(Enc *enc, MTLRenderPassDescriptor *rp);
int mc_last_compute_group(void);
void mc_pre_end_encoders(Enc *enc);
id<MTLComputeCommandEncoder> mc_render_suspend(Enc *enc);
id<MTLBlitCommandEncoder> mc_blit(Enc *enc);
void mc_set_rp_log(int on);
id<MTLCommandBuffer> mc_frame_cmd(Enc *enc);
void mc_render_resume(Enc *enc, id<MTLComputeCommandEncoder> compute);
extern const char *mc_reopen_why;
void mc_render_reopen(Enc *enc);
extern void (*mc_reopen_hook)(Enc *enc);
id<MTLBuffer> mc_buffer_private(Ctx *ctx, id<MTLBuffer> src, uint64_t size);
MTLMathMode mc_math(void);
