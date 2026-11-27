# ReMax Ads Core

This module contains `ads-core/src/main` from ReMax Next-Gen SDK
`db4b9685e879ced110183f64b1c3a60c0da138ac` (`1.0.0-alpha01`).
The application combines it with the published adapter, configuration, and UMP artifacts.

The local change adds per-call platform exclusions for presentation queries and submissions.
Existing platform blocks still control loading. Load requests, shared inventory, and preloader
capacity use the existing upstream behavior.

The app applies R8 to the combined runtime graph. The published adapters supply their own
consumer rules for manifest discovery.
