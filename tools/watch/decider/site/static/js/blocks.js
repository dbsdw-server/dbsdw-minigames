// Block snapshot -> what to draw. Each block state gets a shape (how it fills its cell) and a flat colour.
// No Mojang textures: colours are picked by name so terrain reads like a map, with a little per-block jitter.

const DYES = {
  white: 0xe9ecec, orange: 0xf07613, magenta: 0xbd44b3, light_blue: 0x3aafd9, yellow: 0xf8c527, lime: 0x70b919,
  pink: 0xed8dac, gray: 0x3e4447, light_gray: 0x8e8e86, cyan: 0x158991, purple: 0x792aac, blue: 0x35399d,
  brown: 0x724728, green: 0x546d1b, red: 0xa12722, black: 0x1d1d21,
};
const WOODS = {
  pale_oak: 0xe7dcd4, dark_oak: 0x4a3018, oak: 0xa2834f, spruce: 0x725430, birch: 0xc8b77a, jungle: 0xa0734d,
  acacia: 0xa85a32, mangrove: 0x763631, cherry: 0xe3b3ad, bamboo: 0xc4b057, crimson: 0x6a344b, warped: 0x2b6963,
};
// Checked in order: the first keyword found in the name wins.
const NAMED = [
  ["grass_block", 0x6a9c45], ["mycelium", 0x7b6a74], ["podzol", 0x6a4a22], ["dirt_path", 0x9c8148],
  ["coarse_dirt", 0x77553b], ["rooted_dirt", 0x8a6248], ["mud", 0x3c3a3c], ["dirt", 0x86603f], ["farmland", 0x6b4a2c],
  ["moss", 0x5a7a2e], ["clay", 0xa0a6b3], ["red_sand", 0xbe6621], ["sandstone", 0xd8cb9b], ["sand", 0xdbcfa0],
  ["suspicious_gravel", 0x837e7c], ["gravel", 0x837e7c],
  ["deepslate", 0x4d4d52], ["cobbled", 0x55555a], ["tuff", 0x6c6d66], ["calcite", 0xdfe0dc], ["dripstone", 0x86695a],
  ["andesite", 0x88888a], ["diorite", 0xbcbcbc], ["granite", 0x956755], ["blackstone", 0x2d2830], ["basalt", 0x515155],
  ["mossy_cobblestone", 0x6e7d5a], ["cobblestone", 0x7a7a7a], ["stone_brick", 0x7a7a7a], ["smooth_stone", 0x9e9e9e],
  ["bedrock", 0x3a3a3a], ["obsidian", 0x15101f], ["crying_obsidian", 0x2a0f4a],
  ["coal_ore", 0x6e6e6e], ["iron_ore", 0x8f8580], ["copper_ore", 0x7f7a6c], ["gold_ore", 0x9a8d5e], ["redstone_ore", 0x8a5b5b],
  ["lapis_ore", 0x637694], ["diamond_ore", 0x7aa2a0], ["emerald_ore", 0x6c9a77],
  ["iron_block", 0xdcdcdc], ["gold_block", 0xf6d33a], ["diamond_block", 0x62ddd5], ["emerald_block", 0x2ac35a],
  ["lapis_block", 0x1f4ea8], ["redstone_block", 0xaa1b0a], ["coal_block", 0x16161a], ["copper", 0xc06c4f],
  ["netherrack", 0x6e3535], ["nether_brick", 0x2e1519], ["soul_sand", 0x513e32], ["soul_soil", 0x4b3a2f],
  ["glowstone", 0xf0c66d], ["shroomlight", 0xf09a4a], ["magma", 0x8c3c19], ["nether_wart_block", 0x7b0c0c], ["warped_wart", 0x167a78],
  ["crimson_nylium", 0x861f1f], ["warped_nylium", 0x2b7265], ["end_stone", 0xdbdea0], ["purpur", 0xa97ca9],
  ["prismarine", 0x5fa595], ["sea_lantern", 0xc4ddd6], ["quartz", 0xebe5de], ["brick", 0x965c4b], ["terracotta", 0x985e43],
  ["snow", 0xf3fbfb], ["powder_snow", 0xf3fbfb], ["packed_ice", 0x8db4f2], ["blue_ice", 0x74a7f7], ["ice", 0x9fc2f6],
  ["hay", 0xb69b25], ["melon", 0x6f9a2b], ["pumpkin", 0xc77619], ["cactus", 0x5a8a2f], ["bookshelf", 0x7a5a3a],
  ["crafting_table", 0x8a6a40], ["furnace", 0x6b6b6b], ["chest", 0xa2742e], ["barrel", 0x7c5a33], ["anvil", 0x444444],
  ["tnt", 0xc23b2c], ["sponge", 0xc6c047], ["honey", 0xf3a22f], ["slime", 0x75c25d], ["bone_block", 0xe1ddc9],
  ["sculk", 0x0e2a33], ["amethyst", 0x8a62c4], ["mushroom_stem", 0xcbc4b9], ["red_mushroom_block", 0xc0302b], ["brown_mushroom_block", 0x936a4a],
  ["scaffolding", 0xb9934f], ["cobweb", 0xdcdcdc], ["rail", 0x8a7a62], ["torch", 0xf5c242], ["lantern", 0xe0a94a],
  ["campfire", 0xd96b1d], ["ladder", 0x9a7a4a], ["glass", 0xbfe3ee], ["water", 0x2f6fd6], ["lava", 0xf56b1a],
  ["kelp", 0x3f7a2a], ["seagrass", 0x3f8a3a], ["vine", 0x3f7a26], ["sugar_cane", 0x8bbf5a], ["bamboo", 0x7aa13a],
  ["wheat", 0xc9b14a], ["carrots", 0x5e9a2a], ["potatoes", 0x5e9a2a], ["beetroots", 0x5e9a2a], ["sweet_berry", 0x3f6a2a],
  ["poppy", 0xc72a20], ["dandelion", 0xf2d422], ["cornflower", 0x4a6be0], ["allium", 0xb27ae0], ["tulip", 0xe07a3a],
  ["rose", 0xc72a20], ["lilac", 0xc79ad9], ["peony", 0xe6b5d6], ["orchid", 0x3aa5e0], ["azure_bluet", 0xdde6e6],
  ["oxeye", 0xe8e8d0], ["lily_of_the_valley", 0xf0f0f0], ["sunflower", 0xf2c422], ["dead_bush", 0x8a6a3a],
  ["fern", 0x4f8a35], ["short_grass", 0x5f9a3e], ["tall_grass", 0x5f9a3e], ["grass", 0x5f9a3e], ["bush", 0x4f8a35],
  ["sapling", 0x4f8a35], ["lily_pad", 0x2f7a2a], ["redstone_wire", 0x9a1a10], ["button", 0x8a8a8a], ["lever", 0x6a6a6a],
  ["pressure_plate", 0x8a8a8a], ["sign", 0xa2834f], ["banner", 0xd0d0d0], ["bed", 0xb33a3a], ["flower_pot", 0x7a4630],
  ["leaves", 0x3f7a2e], ["wart", 0x7b0c0c], ["stone", 0x7d7d7d],
];

const FULL = 0, CROSS = 1, GLASS = 2, WATER = 3, LAVA = 4, SKIP = 5;
export const KIND = { FULL, CROSS, GLASS, WATER, LAVA, SKIP };

const SKIP_NAMES = /^(air|\?|light|barrier|structure_void|moving_piston|end_gateway|end_portal|nether_portal|bubble_column)$/;
const CROSS_NAMES = /(torch|flower|poppy|dandelion|tulip|orchid|allium|bluet|oxeye|cornflower|lily_of_the_valley|rose_bush|peony|lilac|sunflower|fern|short_grass|tall_grass|^grass$|seagrass|kelp|sapling|dead_bush|bush$|bushes|sugar_cane|wheat|carrots|potatoes|beetroots|sweet_berry|mushroom$|fungus|roots|sprouts|vine|cobweb|chain$|lantern|candle|azalea$|hanging_roots|spore_blossom|glow_lichen|pointed_dripstone|amethyst_bud|amethyst_cluster|pitcher|torchflower|leaf_litter|wildflowers|firefly_bush|cactus_flower|eyeblossom|short_dry_grass|tall_dry_grass)/;
const PLATE_NAMES = /(rail|pressure_plate|redstone_wire|lily_pad|carpet|moss_carpet|pale_moss_carpet|tripwire|repeater|comparator|daylight_detector|sculk_vein|pink_petals|resin_clump|frogspawn)/;
const POST_NAMES = /(fence|wall|iron_bars|glass_pane|pane$|_bars$)/;

export function parse(state) {
  const i = state.indexOf("[");
  const name = i < 0 ? state : state.slice(0, i);
  const props = {};
  if (i >= 0) for (const kv of state.slice(i + 1, -1).split(",")) { const [k, v] = kv.split("="); props[k] = v; }
  return { name, props };
}

function colourOf(name) {
  for (const [dye, c] of Object.entries(DYES)) {
    if (name.startsWith(dye + "_")) {
      if (name.includes("terracotta")) return mix(c, 0x8e5a3e, 0.55);
      if (name.includes("concrete_powder")) return mix(c, 0xffffff, 0.15);
      if (name.includes("glass")) return c;
      return c;
    }
  }
  for (const [wood, c] of Object.entries(WOODS)) {
    if (name.startsWith(wood + "_") || name.startsWith("stripped_" + wood + "_")) {
      if (name.includes("leaves")) break;
      if ((name.endsWith("_log") || name.endsWith("_wood") || name.endsWith("_stem") || name.endsWith("_hyphae")) && !name.startsWith("stripped")) {
        return wood === "birch" ? 0xd7d3cd : mix(c, 0x2a1d10, 0.45);
      }
      return c;
    }
  }
  for (const [k, c] of NAMED) if (name.includes(k)) return c;
  // unknown block: a muted colour from its name, stable between sessions
  let hsh = 0;
  for (let i = 0; i < name.length; i++) hsh = (hsh * 31 + name.charCodeAt(i)) | 0;
  const hue = ((hsh >>> 0) % 360) / 360;
  return hsl(hue, 0.18, 0.5);
}

function mix(a, b, f) {
  const ch = (c, s) => (c >> s) & 255;
  const m = (s) => Math.round(ch(a, s) * (1 - f) + ch(b, s) * f);
  return (m(16) << 16) | (m(8) << 8) | m(0);
}

function hsl(h, s, l) {
  const k = (n) => (n + h * 12) % 12, a = s * Math.min(l, 1 - l);
  const f = (n) => l - a * Math.max(-1, Math.min(k(n) - 3, Math.min(9 - k(n), 1)));
  return (Math.round(f(0) * 255) << 16) | (Math.round(f(8) * 255) << 8) | Math.round(f(4) * 255);
}

/**
 * The look of one palette entry: {kind, colour, box: [x0, y0, z0, x1, y1, z1] inside the cell (FULL only),
 * solid: hides neighbouring faces, name}.
 */
export function style(state) {
  const { name, props } = parse(state);
  const colour = colourOf(name);
  const base = { name, colour, solid: false, kind: FULL, box: [0, 0, 0, 1, 1, 1] };
  if (SKIP_NAMES.test(name) || name.endsWith("_air")) return { ...base, kind: SKIP };
  if (name === "water" || name === "bubble_column") return { ...base, kind: WATER };
  if (name === "lava") return { ...base, kind: LAVA };
  if (name.includes("glass") && !POST_NAMES.test(name)) return { ...base, kind: GLASS };
  if (PLATE_NAMES.test(name)) return { ...base, box: [0, 0, 0, 1, name.includes("carpet") ? 0.0625 : 0.04, 1] };
  if (name === "snow") {
    const layers = Number(props.layers || 1);
    return { ...base, box: [0, 0, 0, 1, layers / 8, 1], solid: layers === 8 };
  }
  if (name.endsWith("_slab")) {
    if (props.type === "double") return { ...base, solid: true };
    return { ...base, box: props.type === "top" ? [0, 0.5, 0, 1, 1, 1] : [0, 0, 0, 1, 0.5, 1] };
  }
  if (name.endsWith("_trapdoor")) {
    if (props.open === "true") return { ...base, box: [0.4, 0, 0.4, 0.6, 1, 0.6] };
    return { ...base, box: props.half === "top" ? [0, 0.8125, 0, 1, 1, 1] : [0, 0, 0, 1, 0.1875, 1] };
  }
  if (name.endsWith("_door")) return { ...base, kind: GLASS, colour };
  if (POST_NAMES.test(name)) {
    if (name.includes("wall") && !name.includes("sign")) return { ...base, box: [0.25, 0, 0.25, 0.75, 1, 0.75] };
    return { ...base, box: [0.375, 0, 0.375, 0.625, 1, 0.625] };
  }
  if (name.endsWith("_stairs")) return { ...base, solid: false };
  if (CROSS_NAMES.test(name) || name.endsWith("_sign") || name.endsWith("_button") || name === "lever" || name === "ladder" ||
      name.includes("coral") || name.endsWith("_head") || name.endsWith("_skull") || name.endsWith("_banner")) {
    return { ...base, kind: CROSS };
  }
  if (name.includes("chest") || name === "enchanting_table" || name === "stonecutter") return { ...base, box: [0.06, 0, 0.06, 0.94, name.includes("chest") ? 0.875 : 0.75, 0.94] };
  if (name.endsWith("_bed")) return { ...base, box: [0, 0, 0, 1, 0.5625, 1] };
  if (name === "dirt_path" || name === "farmland") return { ...base, box: [0, 0, 0, 1, 0.9375, 1], solid: false };
  if (name.endsWith("_leaves")) return { ...base, solid: true, leaves: true };
  if (name === "cactus") return { ...base, box: [0.0625, 0, 0.0625, 0.9375, 1, 0.9375] };
  return { ...base, solid: true };
}

/** Decodes the run lengths into a Uint16Array of palette indices (x fastest, then z, then y). */
export function decode(blocks) {
  const [sx, sy, sz] = blocks.size;
  const out = new Uint16Array(sx * sy * sz);
  let o = 0;
  const rle = blocks.rle;
  for (let i = 0; i + 1 < rle.length; i += 2) {
    out.fill(rle[i], o, Math.min(out.length, o + rle[i + 1]));
    o += rle[i + 1];
  }
  return out;
}
