// Modified for Russet: the per-encoder GPU profile (-Dmcopt.metal.trace) times and names the water's scene copy; the baked waves'
// texture is made again at a new size (the preset changed while the game runs).
// Copyright 2026 mcopt-shade contributors
//
// Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the
// License. You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0. Unless required by applicable
// law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES
// OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and
// limitations under the License.
//
// Native shading's water module (-Dmcopt.shade=true, mcopt.shade.water; Java side mcopt.metal.shade.water.ShadeWater,
// shader side resources/mcopt/shade/water.metal). Two jobs:
//
//  1. The scene copy (bible hook H6): when the main pass switches to Sodium's translucent terrain, the open render encoder
//     is ended (its attachments stored), colour attachment 0 and the depth attachment are copied with one blit encoder
//     into textures of the same format and size (private, ShaderRead only, so they stay losslessly compressed), and the
//     pass is reopened on the same attachments with their contents loaded back. The water draws that follow read what
//     is behind and around them (refraction, absorption, foam, screen-space reflections) from the copies.
//  2. The bindings, fragment stage only, on every render encoder native shading binds (ShadeBindings.bind):
//       texture(18)  sceneCopy  texture2d<half>  the copy of colour attachment 0 (a 1x1 dummy until the first capture)
//       texture(19)  depthCopy  depth2d<float>   the copy of the depth attachment (a 1x1 dummy until the first capture)
//       buffer(23)   ShadeWaterParams (144 bytes, setFragmentBytes): this frame's water sprite rectangles and state; its
//                    state.x is 1 only after this frame's capture, so shaders never trust last frame's copies.
//       texture(29)  (2026-11-06, water.metal SHADE_WATER_RHIST; only while its code is compiled in: params.rhist.w > 0) the
//                    reflection's own history last frame wrote (RGBA16F, the world target's size), texture(30) this frame's
//                    (written by the water's fragments: ShaderWrite). The two swap roles once per frame (mc_water_params).
//     Slots: the bible reserves texture(17-19) for pass-local inputs (17 is M1's sky LUT); buffer 23 is free in every
//     pipeline that binds shade globals (far terrain's own pipelines use 22-28 but rebind shade after drawing).
// Manual retain/release (the dylib builds with -fno-objc-arc), like the other files.
#import "mcmetal.h"

const void *mc_shade_frame_bytes(void);
int mc_shade_bind_render(id<MTLRenderCommandEncoder> r);

typedef struct {
	float still[4];
	float flow[4];
	float state[4];
	float tune[4];
	float swell[4];
	float swell2[4];
	float swell3[4];
	float rhist[4];
	float mirror[4];
	float far[4];
} WaterParams;

typedef struct {
	id<MTLTexture> color, depth;
	id<MTLTexture> dummyColor, dummyDepth;
	id<MTLTexture> waves;
	id<MTLTexture> detail;
	id<MTLTexture> swell;
	int detailBaked, swellBaked, swellValid;
	id<MTLTexture> hz, dummyHz;
	id<MTLRenderPipelineState> hzPso;
	id<MTLTexture> pyr, pyrTop, pyrFar;
	id<MTLRenderPipelineState> pyrPso, pyr2Pso;
	WaterParams params;
	int captures;
	id<MTLTexture> rh[2], dummyRh;
	int rhCur, rhCaptured;
	int dev;
} WaterState;

static WaterState *water;

WaterState *mc_water_new(Ctx *ctx) {
	@autoreleasepool {
		WaterState *s = calloc(1, sizeof(WaterState));
		MTLTextureDescriptor *td = [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:MTLPixelFormatRGBA8Unorm width:1 height:1 mipmapped:NO];
		td.storageMode = MTLStorageModePrivate;
		td.usage = MTLTextureUsageShaderRead;
		s->dummyColor = [ctx->device newTextureWithDescriptor:td];
		s->dummyColor.label = @"mcopt shade water: no scene copy";
		td.pixelFormat = MTLPixelFormatDepth32Float;
		s->dummyDepth = [ctx->device newTextureWithDescriptor:td];
		s->dummyDepth.label = @"mcopt shade water: no depth copy";
		td.pixelFormat = MTLPixelFormatR32Float;
		td.storageMode = MTLStorageModeShared;
		s->dummyHz = [ctx->device newTextureWithDescriptor:td];
		float zero = 0.0f;
		[s->dummyHz replaceRegion:MTLRegionMake2D(0, 0, 1, 1) mipmapLevel:0 withBytes:&zero bytesPerRow:4];
		s->dummyHz.label = @"mcopt shade water: no coarse depth";
		td.pixelFormat = MTLPixelFormatRGBA16Float;
		td.storageMode = MTLStorageModePrivate;
		td.usage = MTLTextureUsageShaderRead | MTLTextureUsageShaderWrite;
		s->dummyRh = [ctx->device newTextureWithDescriptor:td];
		s->dummyRh.label = @"mcopt shade water: no reflection history";
		water = s;
		return s;
	}
}

void mc_water_free(WaterState *s) {
	if (!s) return;
	if (water == s) water = NULL;
	[s->color release];
	[s->depth release];
	[s->dummyColor release];
	[s->dummyDepth release];
	[s->waves release];
	[s->detail release];
	[s->swell release];
	[s->hz release];
	[s->dummyHz release];
	[s->hzPso release];
	[s->pyr release];
	[s->pyrTop release];
	[s->pyrFar release];
	[s->pyrPso release];
	[s->pyr2Pso release];
	[s->rh[0] release];
	[s->rh[1] release];
	[s->dummyRh release];
	free(s);
}

void mc_water_params(WaterState *s, const float *p) {
	memcpy(&s->params, p, sizeof(WaterParams));
	s->dev = (int) s->params.state[0];
	s->params.state[0] = 0.0f;
	s->rhCur ^= 1;
	s->params.rhist[1] = s->rhCaptured && s->rh[0] && s->rh[1] ? 1.0f : 0.0f;
	s->params.rhist[2] = s->rhCur ? 1.0f : -1.0f;
	s->rhCaptured = 0;
}

static int rhistTargets(Ctx *ctx, WaterState *s, NSUInteger w, NSUInteger h) {
	if (s->rh[0] && s->rh[1] && s->rh[0].width == w && s->rh[0].height == h) return 0;
	MTLTextureDescriptor *td = [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:MTLPixelFormatRGBA16Float width:w height:h mipmapped:NO];
	td.storageMode = MTLStorageModePrivate;
	td.usage = MTLTextureUsageShaderRead | MTLTextureUsageShaderWrite | MTLTextureUsageRenderTarget;
	for (int i = 0; i < 2; i++) {
		[s->rh[i] release];
		s->rh[i] = [ctx->device newTextureWithDescriptor:td];
		s->rh[i].label = i ? @"mcopt shade water: reflection history B" : @"mcopt shade water: reflection history A";
	}
	return 1;
}

static id<MTLTexture> copyTarget(Ctx *ctx, id<MTLTexture> old, id<MTLTexture> like, NSString *label) {
	if (old && old.width == like.width && old.height == like.height && old.pixelFormat == like.pixelFormat) return old;
	[old release];
	MTLTextureDescriptor *td = [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:like.pixelFormat width:like.width height:like.height mipmapped:NO];
	td.storageMode = MTLStorageModePrivate;
	td.usage = MTLTextureUsageShaderRead;
	id<MTLTexture> t = [ctx->device newTextureWithDescriptor:td];
	t.label = label;
	return t;
}

void mc_water_bind(Enc *enc) {
	id<MTLRenderCommandEncoder> r = enc->render;
	WaterState *s = water;
	if (!r || !s) return;
	int valid = s->params.state[0] > 0.5f;
	[r setFragmentTexture:valid ? s->color : s->dummyColor atIndex:18];
	[r setFragmentTexture:valid ? s->depth : s->dummyDepth atIndex:19];
	[r setFragmentTexture:s->params.state[3] > 0.5f ? s->waves : s->dummyColor atIndex:20];
	[r setFragmentTexture:s->params.state[3] > 0.5f ? (s->detailBaked && s->detail ? s->detail : s->waves) : s->dummyColor atIndex:22];
	[r setFragmentTexture:valid && s->pyr && s->pyrPso && s->pyr2Pso ? s->pyr : valid && s->hz && s->hzPso ? s->hz : s->dummyHz atIndex:21];
	if (s->pyrPso && s->hzPso) [r setFragmentTexture:valid && s->hz ? s->hz : s->dummyHz atIndex:31];
	[r setFragmentBytes:&s->params length:sizeof(WaterParams) atIndex:23];
	if (s->params.rhist[3] > 0.0f) {
		int have = s->rh[0] && s->rh[1];
		[r setFragmentTexture:have ? s->rh[s->rhCur ^ 1] : s->dummyColor atIndex:29];
		[r setFragmentTexture:have ? s->rh[s->rhCur] : s->dummyRh atIndex:30];
	}
}

int mc_water_capture(Enc *enc, WaterState *s) {
	if (!enc->render || !enc->depth || enc->colorCount < 1 || !enc->colors[0]) return 0;
	id<MTLTexture> color = enc->colors[0], depth = enc->depth;
	if (color.storageMode == MTLStorageModeMemoryless || depth.storageMode == MTLStorageModeMemoryless || color.sampleCount != 1 || depth.sampleCount != 1) return 0;
	@autoreleasepool {
		s->color = copyTarget(enc->ctx, s->color, color, @"mcopt shade water: scene copy");
		s->depth = copyTarget(enc->ctx, s->depth, depth, @"mcopt shade water: depth copy");
		if (!s->color || !s->depth) return 0;
		id<MTLCommandBuffer> cb = mc_frame_cmd(enc);
		NSUInteger cw = enc->width > 0 ? MIN((NSUInteger) enc->width, MIN(color.width, depth.width)) : MIN(color.width, depth.width);
		NSUInteger ch = enc->height > 0 ? MIN((NSUInteger) enc->height, MIN(color.height, depth.height)) : MIN(color.height, depth.height);
		bool whole = cw == color.width && ch == color.height && cw == depth.width && ch == depth.height;
		{
			id<MTLBlitCommandEncoder> b = [mc_profiled_blit(enc, cb) autorelease];  // Russet: timed when profiled
			b.label = @"mcopt shade water: scene copy";
			if (whole) {
				[b copyFromTexture:color toTexture:s->color];
				[b copyFromTexture:depth toTexture:s->depth];
			} else {
				[b copyFromTexture:color sourceSlice:0 sourceLevel:0 sourceOrigin:MTLOriginMake(0, 0, 0) sourceSize:MTLSizeMake(cw, ch, 1)
					toTexture:s->color destinationSlice:0 destinationLevel:0 destinationOrigin:MTLOriginMake(0, 0, 0)];
				[b copyFromTexture:depth sourceSlice:0 sourceLevel:0 sourceOrigin:MTLOriginMake(0, 0, 0) sourceSize:MTLSizeMake(cw, ch, 1)
					toTexture:s->depth destinationSlice:0 destinationLevel:0 destinationOrigin:MTLOriginMake(0, 0, 0)];
			}
			[b endEncoding];
		}
		NSUInteger pyrFarW = 0, pyrFarH = 0, pyrFarY = 0;
		int marches = s->params.tune[1] > 0.0f && s->params.tune[2] > 0.0f && !(s->dev & 1);
		if (s->pyrPso && s->pyr2Pso && marches) {
			NSUInteger ew = (depth.width + 7) / 8, eh = (depth.height + 7) / 8;
			NSUInteger bw = (depth.width + 15) / 16, bh = (depth.height + 15) / 16;
			NSUInteger tw = (depth.width + 127) / 128, th = (depth.height + 127) / 128;
			if (!s->pyr || s->pyr.width != bw || s->pyr.height != bh + th) {
				[s->pyr release];
				[s->pyrTop release];
				[s->pyrFar release];
				MTLTextureDescriptor *td = [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:MTLPixelFormatRG16Float width:bw height:bh + th mipmapped:NO];
				td.storageMode = MTLStorageModePrivate;
				td.usage = MTLTextureUsageShaderRead | MTLTextureUsageRenderTarget;
				s->pyr = [enc->ctx->device newTextureWithDescriptor:td];
				s->pyr.label = @"mcopt shade water: depth pyramid";
				td.width = ew;
				td.height = eh;
				s->pyrTop = [enc->ctx->device newTextureWithDescriptor:td];
				s->pyrTop.label = @"mcopt shade water: depth pyramid, 8-pixel blocks";
				td.width = tw;
				td.height = th;
				s->pyrFar = [enc->ctx->device newTextureWithDescriptor:td];
				s->pyrFar.label = @"mcopt shade water: depth pyramid, 128-pixel blocks";
			}
			NSUInteger vw = (cw + 7) / 8, vh = (ch + 7) / 8;
			NSUInteger mw = (cw + 15) / 16, mh = (ch + 15) / 16;
			pyrFarW = (cw + 127) / 128;
			pyrFarH = (ch + 127) / 128;
			pyrFarY = bh;
			for (int level = 0; level < 3; level++) {
				MTLRenderPassDescriptor *rp = [MTLRenderPassDescriptor renderPassDescriptor];
				id<MTLTexture> dst = level == 0 ? s->pyrTop : level == 1 ? s->pyr : s->pyrFar;
				NSUInteger w = level == 0 ? vw : level == 1 ? mw : pyrFarW, h = level == 0 ? vh : level == 1 ? mh : pyrFarH;
				rp.colorAttachments[0].texture = dst;
				rp.colorAttachments[0].loadAction = MTLLoadActionDontCare;
				rp.colorAttachments[0].storeAction = MTLStoreActionStore;
				if (w < dst.width || h < dst.height) {
					rp.renderTargetWidth = MIN(w, dst.width);
					rp.renderTargetHeight = MIN(h, dst.height);
				}
				id<MTLRenderCommandEncoder> r = [cb renderCommandEncoderWithDescriptor:rp];
				r.label = level == 0 ? @"mcopt shade water: depth pyramid 8" : level == 1 ? @"mcopt shade water: depth pyramid 16" : @"mcopt shade water: depth pyramid 128";
				[r setRenderPipelineState:level ? s->pyr2Pso : s->pyrPso];
				[r setFragmentTexture:level == 0 ? depth : level == 1 ? s->pyrTop : s->pyr atIndex:0];
				int32_t u[8] = {level == 2 ? 8 : 2, 0, 0, level == 2 ? 4 : 1, (int32_t) (level == 0 ? cw : level == 1 ? vw : mw), (int32_t) (level == 0 ? ch : level == 1 ? vh : mh), 0, 0};
				[r setViewport:(MTLViewport) {0, 0, (double) w, (double) h, 0, 1}];
				[r setScissorRect:(MTLScissorRect) {0, 0, w, h}];
				[r setFragmentBytes:u length:sizeof(u) atIndex:0];
				[r drawPrimitives:MTLPrimitiveTypeTriangle vertexStart:0 vertexCount:3];
				[r endEncoding];
			}
			if (pyrFarW > 0 && s->pyrFar && s->pyr) {
				id<MTLBlitCommandEncoder> pb = [cb blitCommandEncoder];
				pb.label = @"mcopt shade water: pyr128 copy";
				[pb copyFromTexture:s->pyrFar sourceSlice:0 sourceLevel:0 sourceOrigin:MTLOriginMake(0, 0, 0) sourceSize:MTLSizeMake(pyrFarW, pyrFarH, 1)
					toTexture:s->pyr destinationSlice:0 destinationLevel:0 destinationOrigin:MTLOriginMake(0, pyrFarY, 0)];
				[pb endEncoding];
			}
		}
		if (s->hzPso) {
			NSUInteger hw = (depth.width + 1) / 2, hh = (depth.height + 1) / 2;
			if (!s->hz || s->hz.width != hw || s->hz.height != hh) {
				[s->hz release];
				MTLTextureDescriptor *td = [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:MTLPixelFormatR32Float width:hw height:hh mipmapped:NO];
				td.storageMode = MTLStorageModePrivate;
				td.usage = MTLTextureUsageShaderRead | MTLTextureUsageRenderTarget;
				s->hz = [enc->ctx->device newTextureWithDescriptor:td];
				s->hz.label = @"mcopt shade water: coarse depth";
			}
			NSUInteger lhw = (cw + 1) / 2, lhh = (ch + 1) / 2;
			MTLRenderPassDescriptor *rp = [MTLRenderPassDescriptor renderPassDescriptor];
			rp.colorAttachments[0].texture = s->hz;
			rp.colorAttachments[0].loadAction = MTLLoadActionDontCare;
			rp.colorAttachments[0].storeAction = MTLStoreActionStore;
			if (!whole) {
				rp.renderTargetWidth = MIN(lhw, s->hz.width);
				rp.renderTargetHeight = MIN(lhh, s->hz.height);
			}
			int prof = mc_profile_rp(enc, rp);
			id<MTLRenderCommandEncoder> r = [cb renderCommandEncoderWithDescriptor:rp];
			r.label = @"mcopt shade water: coarse depth";
			if (prof) mc_profile_note(enc, r, 'S', "");
			if (!whole) [r setViewport:(MTLViewport) {0, 0, (double) lhw, (double) lhh, 0, 1}];
			[r setRenderPipelineState:s->hzPso];
			[r setFragmentTexture:depth atIndex:0];
			[r drawPrimitives:MTLPrimitiveTypeTriangle vertexStart:0 vertexCount:3];
			[r endEncoding];
		}
		if (s->params.rhist[0] > 0.0f && s->params.rhist[3] > 0.0f) {
			if (rhistTargets(enc->ctx, s, color.width, color.height)) {
				s->params.rhist[1] = 0.0f;
				for (int i = 0; i < 2; i++) {
					if (!s->rh[i]) continue;
					MTLRenderPassDescriptor *rp = [MTLRenderPassDescriptor renderPassDescriptor];
					rp.colorAttachments[0].texture = s->rh[i];
					rp.colorAttachments[0].loadAction = MTLLoadActionClear;
					rp.colorAttachments[0].clearColor = MTLClearColorMake(0, 0, 0, 0);
					rp.colorAttachments[0].storeAction = MTLStoreActionStore;
					id<MTLRenderCommandEncoder> c = [cb renderCommandEncoderWithDescriptor:rp];
					c.label = @"mcopt shade water: reflection history clear";
					[c endEncoding];
				}
			}
			if (!s->rh[0] || !s->rh[1]) s->params.rhist[1] = 0.0f;
			s->rhCaptured = s->rh[0] && s->rh[1];
		}
		{
			static int dumpAt = -1;
			static const char *dumpPath;
			if (dumpAt < 0) {
				dumpPath = getenv("MCOPT_WATER_DUMP");
				const char *at = getenv("MCOPT_WATER_DUMP_AT");
				dumpAt = dumpPath ? (at ? atoi(at) : 600) : 0;
			}
			const void *fb = mc_shade_frame_bytes();
			if (dumpAt > 0 && s->captures + 1 == dumpAt && fb) {
				id<MTLBuffer> out = [enc->ctx->device newBufferWithLength:cw * ch * 4 options:MTLResourceStorageModeShared];
				id<MTLBlitCommandEncoder> db = [cb blitCommandEncoder];
				[db copyFromTexture:depth sourceSlice:0 sourceLevel:0 sourceOrigin:MTLOriginMake(0, 0, 0) sourceSize:MTLSizeMake(cw, ch, 1)
					toBuffer:out destinationOffset:0 destinationBytesPerRow:cw * 4 destinationBytesPerImage:cw * ch * 4];
				[db endEncoding];
				id<MTLBuffer> pout = nil;
				NSUInteger pw = s->pyr ? s->pyr.width : 0, ph = s->pyr ? s->pyr.height : 0;
				if (s->pyr && s->pyrPso && s->pyr2Pso) {
					pout = [enc->ctx->device newBufferWithLength:pw * ph * 4 options:MTLResourceStorageModeShared];
					id<MTLBlitCommandEncoder> pbl = [cb blitCommandEncoder];
					[pbl copyFromTexture:s->pyr sourceSlice:0 sourceLevel:0 sourceOrigin:MTLOriginMake(0, 0, 0) sourceSize:MTLSizeMake(pw, ph, 1)
						toBuffer:pout destinationOffset:0 destinationBytesPerRow:pw * 4 destinationBytesPerImage:pw * ph * 4];
					[pbl endEncoding];
				}
				NSData *frame = [NSData dataWithBytes:fb length:1024];
				NSString *prefix = [NSString stringWithUTF8String:dumpPath];
				NSUInteger w = cw, h = ch;
				[cb addCompletedHandler:^(id<MTLCommandBuffer> done) {
					[[NSData dataWithBytes:out.contents length:w * h * 4] writeToFile:[prefix stringByAppendingString:@".depth"] atomically:YES];
					[frame writeToFile:[prefix stringByAppendingString:@".frame"] atomically:YES];
					[[[NSString stringWithFormat:@"%lu %lu\n", (unsigned long) w, (unsigned long) h] dataUsingEncoding:NSUTF8StringEncoding]
						writeToFile:[prefix stringByAppendingString:@".size"] atomically:YES];
					if (pout) {
						[[NSData dataWithBytes:pout.contents length:pw * ph * 4] writeToFile:[prefix stringByAppendingString:@".pyr"] atomically:YES];
						[[[NSString stringWithFormat:@"%lu %lu\n", (unsigned long) pw, (unsigned long) ph] dataUsingEncoding:NSUTF8StringEncoding]
							writeToFile:[prefix stringByAppendingString:@".pyrsize"] atomically:YES];
						[pout release];
					}
					[out release];
				}];
			}
		}
		mc_reopen_why = "after water copy";
		mc_render_reopen(enc);
	}
	s->params.state[0] = 1.0f;
	s->captures++;
	mc_water_bind(enc);
	return 1;
}

void mc_water_set_hz(WaterState *s, id<MTLRenderPipelineState> pso) {
	[pso retain];
	[s->hzPso release];
	s->hzPso = pso;
}

void mc_water_set_pyr(WaterState *s, id<MTLRenderPipelineState> pso, id<MTLRenderPipelineState> pso2) {
	[pso retain];
	[pso2 retain];
	[s->pyrPso release];
	[s->pyr2Pso release];
	s->pyrPso = pso;
	s->pyr2Pso = pso2;
}

static id<MTLTexture> wavesTexture(Ctx *ctx, int size, NSString *label) {
	if (size < 64) size = 64;
	@autoreleasepool {
		MTLTextureDescriptor *td = [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:MTLPixelFormatRGBA16Float width:size height:size mipmapped:YES];
		td.storageMode = MTLStorageModePrivate;
		td.usage = MTLTextureUsageShaderRead | MTLTextureUsageRenderTarget;
		id<MTLTexture> t = [ctx->device newTextureWithDescriptor:td];
		t.label = label;
		return t;
	}
}

id<MTLTexture> mc_water_waves(Ctx *ctx, WaterState *s, int size) {
	if (s->waves && (int) s->waves.width != (size < 64 ? 64 : size)) {
		[s->waves release];
		s->waves = nil;
	}
	if (!s->waves) s->waves = wavesTexture(ctx, size, @"mcopt shade water: baked waves");
	s->swellBaked = 0;
	return s->waves;
}

id<MTLTexture> mc_water_waves_detail(Ctx *ctx, WaterState *s, int size) {
	if (!s->detail) s->detail = wavesTexture(ctx, size, @"mcopt shade water: baked ripples");
	s->detailBaked = 1;
	return s->detail;
}

id<MTLTexture> mc_water_waves_swell(Ctx *ctx, WaterState *s, int size) {
	if (!s->swell) s->swell = wavesTexture(ctx, size, @"mcopt shade water: baked swell");
	s->swellBaked = 1;
	s->swellValid = 1;
	return s->swell;
}

void mc_water_waves_done(Enc *enc, WaterState *s) {
	if (!s->waves) return;
	@autoreleasepool {
		id<MTLCommandBuffer> cb = mc_frame_cmd(enc);
		id<MTLBlitCommandEncoder> b = [cb blitCommandEncoder];
		b.label = @"mcopt shade water: wave mips";
		[b generateMipmapsForTexture:s->waves];
		if (s->detailBaked && s->detail) [b generateMipmapsForTexture:s->detail];
		if (s->swellBaked && s->swell) [b generateMipmapsForTexture:s->swell];
		[b endEncoding];
	}
	s->params.state[3] = 1.0f;
	s->params.far[3] = (s->swellValid && s->swell) ? 1.0f : 0.0f;
}

void mc_water_waves_keep(WaterState *s) {
	if (s->waves) s->params.state[3] = 1.0f;
	if (s->swellValid && s->swell) s->params.far[3] = 1.0f;
}

id<MTLTexture> mc_water_scene_copy(WaterState *s) { return s->color; }
id<MTLTexture> mc_water_depth_copy(WaterState *s) { return s->depth; }
