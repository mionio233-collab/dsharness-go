package io.github.hakunm.deepseekharness.local

/**
 * 目录模型的下载源登记表（自动生成，2026-10-15 核对）。
 *
 * - [sha256]：Hugging Face 固定 revision 下的 LFS SHA-256。所有下载源都按它校验，
 *   因此即便从国内镜像下载，得到的也一定是与官方逐字节一致的文件。
 * - [modelScope]：在魔搭 ModelScope 同名仓库（master 分支）中找到、且字节数与 SHA-256
 *   均与官方一致的条目。未收录的条目（如 SDXS、SD-Turbo）国内只走 hf-mirror 镜像。
 *
 * 核对方式：HF /api/models/{repo}/tree/{revision} 与
 * ModelScope /api/v1/models/{repo}/repo/files?Revision=master&Recursive=true 逐文件比对。
 * 新增目录条目时请同步补充这里，否则该条目只有 Hugging Face 官方源与 hf-mirror。
 */
internal object ModelSourceRegistry {
    val sha256: Map<String, String> = mapOf(
        "qwen3-0.6b" to "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a",
        "qwen2.5-0.5b" to "6eb923e7d26e9cea28811e1a8e852009b21242fb157b26149d3b188f3a8c8653",
        "gemma-3-1b" to "8270790f3ab69fdfe860b7b64008d9a19986d8df7e407bb018184caa08798ebd",
        "llama-3.2-1b" to "6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83",
        "qwen2.5-coder-1.5b" to "f530705d447660a4336c329981af164b471b60b974b1d808d57e8ec9fe23b239",
        "smollm2-1.7b" to "77665ea4815999596525c636fbeb56ba8b080b46ae85efef4f0d986a139834d7",
        "qwen3-1.7b" to "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897",
        "qwen2.5-1.5b" to "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
        "gemma-2-2b" to "e0aee85060f168f0f2d8473d7ea41ce2f3230c1bc1374847505ea599288a7787",
        "qwen2.5-3b" to "9c9f56a391a3abbd5b89d0245bf6106081bcc3173119d4229235dd9d23253f94",
        "llama-3.2-3b" to "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff",
        "phi-3.5-mini" to "e4165e3a71af97f1b4820da61079826d8752a2088e313af0c7d346796c38eff5",
        "gemma-4-e2b-q3_k_m" to "086e2f5ba85057f8f19712e3160a644728f74f323c9feeac4cd73fab11b43085",
        "gemma-4-e2b-q4_k_m" to "740185b21d22ceb83a11c3aa62ad5842ef32c70f6096d756bbee85a1e4ec34b8",
        "gemma-4-e2b-q5_k_m" to "90293b8cdaf9c973012bf4df8a1e92bde7d74ad66a4fe56cf905ccd563d660c5",
        "gemma-4-e2b-ud-iq2_m" to "3d95ada2a122c9c0b42803317239b64b262ac9226a307ff895b3d87eec0c2acd",
        "gemma-4-e4b-q3_k_m" to "0980898d0e7d9c75cea05141bf4010393312101ef6cf5b31f8197e0de18655f4",
        "gemma-4-e4b-q4_k_m" to "85a896a047553e842f25297ee5b031d64ff30147d9c4af17b1e4b394cd1fab87",
        "gemma-4-e4b-q5_k_m" to "a5d6e634db151368d2caa4270fd32ab604d96c2d1291950586989f46d8e17d36",
        "gemma-4-e4b-ud-iq2_m" to "ae7c1bd7867d2037c3d5b281c151319380a00f9f9f8de2cc8b507aef5d6a31b9",
        "qwen3.5-0.8b-q3_k_m" to "c49ad509cd0a3f8584c4eff50d84202336bf9475b8a724c89f4061687c1fb510",
        "qwen3.5-0.8b-q4_k_m" to "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
        "qwen3.5-0.8b-q5_k_m" to "c3ef5827b322c4be08a3a26ce424460d8b37daf593356c2cc1f4e40a7ab0581b",
        "qwen3.5-2b-q3_k_m" to "8b049f98461020b7e15797e13413fc63b9b500ffa883c74618b618ecbc2bfccf",
        "qwen3.5-2b-q4_k_m" to "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223",
        "qwen3.5-2b-q5_k_m" to "1885b3a9195f8cc09da9a7a7a75afdc1e8d5cbf9fc4a499c3961dddea37098ac",
        "qwen3.5-4b-q3_k_m" to "d6981ab4d77ba712b48ef69d69042d75b5e39b9dce5fb5a5b054fd08e06afb95",
        "qwen3.5-4b-q4_k_m" to "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4",
        "qwen3.5-4b-q5_k_m" to "8814232b85594dcd46c50e5b8b29324a7efe9e746edbe8a3d1df3d3fce7aad39",
        "qwen3-4b-q3_k_m" to "e78ff54a67f3b3f57e637fbf0770d5b73c1e215ea7c0153980f1e8140c2b2486",
        "qwen3-4b-q4_k_m" to "f6f851777709861056efcdad3af01da38b31223a3ba26e61a4f8bf3a2195813a",
        "qwen3-4b-q5_k_m" to "37edbd37f5b7a4d4e7a766400c57def1f790e809de03513b86bf11bb06979695",
        "gemma-3-4b-q3_k_m" to "cd0dc2ce517f0c2764a7a7d1274c935335fa56092bb62b39e06546fb599c382d",
        "gemma-3-4b-q4_k_m" to "04a43a22e8d2003deda5acc262f68ec1005fa76c735a9962a8c77042a74a7d19",
        "gemma-3-4b-q5_k_m" to "974e5c2f13c321fc3258b6fbf2ce326a09d8ace511aa6846df1db62baf7df7d4",
        "smollm2-135m-q3_k_m" to "0b431be309b25c9496463b3362d89a7156c44cdd899ee64f1390f11a059188ef",
        "smollm2-135m-q4_k_m" to "2e8040ceae7815abe0dcb3540b9995eaa1fa0d2ca9e797d0a635ae4433c68c2d",
        "smollm2-135m-q5_k_m" to "731d0c9cf598dada9712242ceddcca88aa0502fc8f9b8f773917df9f9113463a",
        "smollm2-360m-q3_k_m" to "39683fe57014873905cf7fa25a5beecf36d355b900a0270eb049fd560c85cf63",
        "smollm2-360m-q4_k_m" to "2fa3f013dcdd7b99f9b237717fa0b12d75bbb89984cc1274be1471a465bac9c2",
        "smollm2-360m-q5_k_m" to "5fa72b081370dbfc015f0be3fe71aa2ae78b620fd5c1d1f484fb976bab7dae73",
        "smollm3-3b-q3_k_m" to "d9709768b02f4952ddea7481e34c0950a98a41229b1653d5a4476f7cf525f815",
        "smollm3-3b-q4_k_m" to "4de907d2d388a5508fb7cb443a06effe14cce3518b0a78d3bdd9e74d9edce989",
        "smollm3-3b-q5_k_m" to "b8018a9870aa26be4f61f7b8bbc100c11750104b27de3578cc39f2f88cc8b229",
        "deepseek-r1-qwen-1.5b-q3_k_m" to "b1094879ee7e222cba5be013e6de2d0658c64f91aef5d3c9bff0db5cefbfa020",
        "deepseek-r1-qwen-1.5b-q4_k_m" to "1741e5b2d062b07acf048bf0d2c514dadf2a48f94e2b4aa0cfe069af3838ee2f",
        "deepseek-r1-qwen-1.5b-q5_k_m" to "4d8f6465e96258cf44303eb02812c391d15f6c77f0d72e47757c98fd14994608",
        "deepseek-r1-qwen-7b-q3_k_m" to "5c4f966a3b2907e08734dff2bea87acb01ec868a07ca1d8f7e30a3c6c62a98f3",
        "deepseek-r1-qwen-7b-q4_k_m" to "731ece8d06dc7eda6f6572997feb9ee1258db0784827e642909d9b565641937b",
        "deepseek-r1-qwen-7b-q5_k_m" to "7b736fc4913dce4c7fbcebe5cb965a2fa7314a14b59e25fb53d415f9d18d7aa1",
        "phi-4-mini-q3_k_m" to "8eb40b196ca664365bb0012eac556e9700345fcf68b41cfc35e8bf4a47687653",
        "phi-4-mini-q4_k_m" to "88c00229914083cd112853aab84ed51b87bdf6b9ce42f532d8c85c7c63b1730a",
        "phi-4-mini-q5_k_m" to "b5a981febb25f218762d52411f5a4af6aad8b3a203bb1004a576545350ad08e3",
        "mistral-7b-v0.3-q3_k_m" to "145b11df092f04bbecb9fd99e83d1f3d8a6d1e53805682bfba1fe314f306e1d5",
        "mistral-7b-v0.3-q4_k_m" to "1270d22c0fbb3d092fb725d4d96c457b7b687a5f5a715abe1e818da303e562b6",
        "mistral-7b-v0.3-q5_k_m" to "0374072546aaf1257d1e34610edb11b691730d8ef7d44b5629693a2dd8e8d472",
        "qwen4-35b-a3b-iq2_xs" to "557255ac4a25fdf2f5339a1257c7a5382f9b0f94ecd363c66c6f1b7ac2148bf2",
        "qwen4-35b-a3b-q3_k_m" to "e36621e05ecf7f35b40ed0b774fed9a0875f7862956842c3b3cb22fe2899b713",
        "qwen4-35b-a3b-q4_k_m" to "e460b427a02773d2efb8f7c267460763333991ef46fb7e6db632894f7a2da3e7",
        "qwen4-35b-a3b-vision" to "a9a7a9f782a7865bf7df063814d0c7914d4c726979c397f9bcad7bd8a79cc491",
        "gemma-4-e2b-vision" to "140be8d7849741f88c50757d529b84373ee8e27052cc2236855b537f4a8215fa",
        "gemma-4-e4b-vision" to "ddf46c21d7078e95338cfc22306b19b276a29a5ad089023449dd54d4b6170a51",
        "sd-sdxs-512" to "409ab23582ee074c6b9d5395784fc0741b0599fb9d138686c69087c71678eb6a",
        "sd-turbo" to "d50be7655f0a554cf8041c145d88b210bd5f3c545423119dee62ae08cae51580",
        "sd-v1-5-q4" to "b8944e9fe0b69b36ae1b5bb0185b3a7b8ef14347fe0fa9af6c64c4829022261f",
        "sd-v1-5-q8" to "d0555243938c62faeefb4ac93f6c7a053ad373a4290c5256bce229aeb193bf94",
        "sd15-realistic-vision-v6-q4" to "04b3a83ff7511dca57e4733d7093f3f5eefd6dc88b1b44ed97279119ccecfa26",
        "sd15-anything-v5-q4" to "9f2facb57132e1c0714262d1d562e334d1f05da259a2a424c3c5b2ee0ae108f2",
        "sd15-lcm-dreamshaper-v7" to "0642060766117fdeb8cae0ccdc73ee974ac5779be1112d0a82f2b965bbd00e15",
        "sd21-base-q4" to "934c951a12233fb8c5034731372748942b503de52206b53b3666900e95db78ae",
        "sdxl-turbo-q8" to "f5659e6cdad699b1432870cc9fe811359e45c8a331687be505d0ba05c8364720",
        "sdxl-lightning-4step-q8" to "3a8b2ea93d0b0c5e72c82ed518aea715203173e2afbf8b7e47335d7f8799ef78",
        "sdxl-realvis-v5-q4" to "12d51f81039aa956ecf096d1a8b955127cf507724f8ef669aeb690c769e795f6",
    )

    val modelScope: Set<String> = setOf(
        "qwen3-0.6b", "qwen2.5-0.5b", "gemma-3-1b", "llama-3.2-1b",
        "qwen2.5-coder-1.5b", "smollm2-1.7b", "qwen3-1.7b", "qwen2.5-1.5b",
        "gemma-2-2b", "qwen2.5-3b", "llama-3.2-3b", "phi-3.5-mini",
        "gemma-4-e2b-q3_k_m", "gemma-4-e2b-q4_k_m", "gemma-4-e2b-q5_k_m", "gemma-4-e2b-ud-iq2_m",
        "gemma-4-e4b-q3_k_m", "gemma-4-e4b-q4_k_m", "gemma-4-e4b-q5_k_m", "gemma-4-e4b-ud-iq2_m",
        "qwen3.5-0.8b-q3_k_m", "qwen3.5-0.8b-q4_k_m", "qwen3.5-0.8b-q5_k_m", "qwen3.5-2b-q3_k_m",
        "qwen3.5-2b-q4_k_m", "qwen3.5-2b-q5_k_m", "qwen3.5-4b-q3_k_m", "qwen3.5-4b-q4_k_m",
        "qwen3.5-4b-q5_k_m", "qwen3-4b-q3_k_m", "qwen3-4b-q4_k_m", "qwen3-4b-q5_k_m",
        "gemma-3-4b-q3_k_m", "gemma-3-4b-q4_k_m", "gemma-3-4b-q5_k_m", "smollm2-135m-q3_k_m",
        "smollm2-135m-q4_k_m", "smollm2-135m-q5_k_m", "smollm2-360m-q3_k_m", "smollm2-360m-q4_k_m",
        "smollm2-360m-q5_k_m", "smollm3-3b-q3_k_m", "smollm3-3b-q4_k_m", "smollm3-3b-q5_k_m",
        "deepseek-r1-qwen-1.5b-q3_k_m", "deepseek-r1-qwen-1.5b-q4_k_m", "deepseek-r1-qwen-1.5b-q5_k_m", "deepseek-r1-qwen-7b-q3_k_m",
        "deepseek-r1-qwen-7b-q4_k_m", "deepseek-r1-qwen-7b-q5_k_m", "phi-4-mini-q3_k_m", "phi-4-mini-q4_k_m",
        "phi-4-mini-q5_k_m", "mistral-7b-v0.3-q3_k_m", "mistral-7b-v0.3-q4_k_m", "mistral-7b-v0.3-q5_k_m",
        "gemma-4-e2b-vision", "gemma-4-e4b-vision", "sd-v1-5-q4", "sd-v1-5-q8",
    )
}
