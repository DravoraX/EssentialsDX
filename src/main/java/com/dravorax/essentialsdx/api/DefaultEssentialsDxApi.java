package com.dravorax.essentialsdx.api;

import com.dravorax.essentialsdx.api.service.HomeService;
import com.dravorax.essentialsdx.api.service.RtpService;
import com.dravorax.essentialsdx.api.service.TeleportService;
import com.dravorax.essentialsdx.api.service.TpaService;
import com.dravorax.essentialsdx.api.service.WarpService;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;

public record DefaultEssentialsDxApi(HomeService homes, WarpService warps, TeleportService teleports,
                                     TpaService tpa, RtpService rtp,
                                     RegionProviderRegistry regions) implements EssentialsDxApi { }

