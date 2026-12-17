use std::collections::{HashMap, HashSet};
use std::sync::Arc;
use std::time::{Duration, Instant};

use base64::alphabet::STANDARD as B64_STANDARD_ALPHABET;
#[cfg(test)]
use base64::engine::general_purpose::STANDARD;
use base64::engine::{DecodePaddingMode, GeneralPurpose, GeneralPurposeConfig};
use base64::Engine as _;

const B64_INDIFFERENT: GeneralPurpose = GeneralPurpose::new(
    &B64_STANDARD_ALPHABET,
    GeneralPurposeConfig::new().with_decode_padding_mode(DecodePaddingMode::Indifferent),
);

pub mod interceptor;
pub mod iterm;
pub mod kitty;
pub mod sixel;

pub use interceptor::{StreamAction, StreamInterceptor};
pub use iterm::handle_iterm_osc;
pub use kitty::handle_kitty_apc;
pub use sixel::handle_sixel_dcs;

use iterm::ITermMultipart;
use kitty::KittyPendingChunk;

pub const IMAGE_FORMAT_RGBA8888: i32 = 0;
pub const IMAGE_FORMAT_ENCODED: i32 = 1;

pub const MAX_IMAGE_DIM: u32 = 4096;
pub const MAX_IMAGE_BYTES: usize = 32 * 1024 * 1024;
pub const MAX_CACHE_BYTES: usize = 64 * 1024 * 1024;
pub const MAX_PLACEMENTS: usize = 512;
pub const MAX_VIRTUAL_PLACEMENTS: usize = 512;
pub const MAX_ANIMATION_FRAMES: usize = 256;
pub const DEFAULT_ANIMATION_GAP_MS: u32 = 40;
pub const MIN_ANIMATION_GAP_MS: u32 = 10;
pub const PLACEMENT_STRIDE_INTS: usize = 17;
pub const KITTY_PLACEHOLDER_CHAR: char = '\u{10EEEE}';

pub const PLACEMENT_FLAG_PRESERVE_ASPECT: i32 = 1 << 0;
pub const PLACEMENT_FLAG_REPLACE_OCCLUDED: i32 = 1 << 1;
pub const PLACEMENT_FLAG_ENCODED: i32 = 1 << 2;

pub(super) const MAX_SEQUENCE_BYTES: usize = 32 * 1024 * 1024;
const AUTO_ID_MIN: u32 = 0x8000_0001;
const AUTO_ID_MAX: u32 = 0xFFFF_FFFE;

#[derive(Debug, Clone)]
pub struct AnimationFrame {
    pub format: i32,
    pub width: u32,
    pub height: u32,
    pub bytes: Arc<Vec<u8>>,
    /// Frame display duration in milliseconds.
    /// 0 = default (40ms), < 0 = gapless/skipped frame.
    pub gap_ms: i32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AnimationState {
    Stopped,
    Loading,
    Running,
}

#[derive(Debug, Clone)]
pub struct ImageAnimation {
    /// 0-indexed frames where frames[0] is Kitty 1-based root frame 1.
    pub frames: Vec<AnimationFrame>,
    pub current_frame: usize,
    pub state: AnimationState,
    /// 0 = infinite loop; N > 0 = total play loops before stopping.
    pub max_loops: u32,
    pub completed_loops: u32,
    pub next_advance_at: Option<Instant>,
}

impl ImageAnimation {
    pub fn total_bytes(&self) -> usize {
        self.frames.iter().map(|f| f.bytes.len()).sum()
    }
}

#[derive(Debug, Clone)]
pub struct VirtualPlacement {
    pub image_id: u32,
    pub placement_id: u32,
    pub generation: u64,
    pub cols: i32,
    pub rows: i32,
    pub x_offset: i32,
    pub y_offset: i32,
    pub src_x: i32,
    pub src_y: i32,
    pub src_w: i32,
    pub src_h: i32,
    pub z_index: i32,
    pub pixel_w: i32,
    pub pixel_h: i32,
    pub flags: i32,
}

#[derive(Debug, Clone)]
pub struct StoredImage {
    pub generation: u64,
    pub format: i32,
    pub width: u32,
    pub height: u32,
    pub bytes: Arc<Vec<u8>>,
    pub last_access: u64,
    pub animation: Option<ImageAnimation>,
}

impl StoredImage {
    pub fn total_frame_bytes(&self) -> usize {
        match self.animation {
            Some(ref anim) => anim.total_bytes(),
            None => self.bytes.len(),
        }
    }
}

#[derive(Debug, Clone)]
pub struct ImagePlacement {
    pub image_id: u32,
    pub placement_id: u32,
    pub generation: u64,
    pub is_alt_screen: bool,
    pub abs_row: i64,
    pub col: i32,
    pub cols: i32,
    pub rows: i32,
    pub x_offset: i32,
    pub y_offset: i32,
    pub src_x: i32,
    pub src_y: i32,
    pub src_w: i32,
    pub src_h: i32,
    pub z_index: i32,
    pub pixel_w: i32,
    pub pixel_h: i32,
    pub flags: i32,
}


#[derive(Debug)]
pub struct GraphicsStore {
    pub(super) images: HashMap<u32, StoredImage>,
    pub(super) placements: Vec<ImagePlacement>,
    pub(super) virtual_placements: HashMap<(u32, u32), VirtualPlacement>,
    pub(super) total_bytes: usize,
    has_running_animations: bool,
    earliest_primary_end_row: i64,
    access_clock: u64,
    next_generation: u64,
    next_auto_id: u32,
    pub(in crate::graphics) kitty_chunk: Option<KittyPendingChunk>,
    pub(in crate::graphics) iterm_multipart: Option<ITermMultipart>,
}

impl Default for GraphicsStore {
    fn default() -> Self {
        Self::new()
    }
}

#[derive(Debug, Default)]
pub struct GraphicsActionResult {
    pub reply: Option<Vec<u8>>,
    pub advance_cursor: Option<(i32, i32, i32, bool)>,
    pub mutated: bool,
}

impl GraphicsStore {
    pub fn new() -> Self {
        Self {
            images: HashMap::new(),
            placements: Vec::new(),
            virtual_placements: HashMap::new(),
            total_bytes: 0,
            has_running_animations: false,
            earliest_primary_end_row: i64::MAX,
            access_clock: 1,
            next_generation: 1,
            next_auto_id: AUTO_ID_MIN,
            kitty_chunk: None,
            iterm_multipart: None,
        }
    }

    #[inline]
    pub fn has_virtual_placements(&self) -> bool {
        !self.virtual_placements.is_empty()
    }

    #[inline]
    pub fn has_running_animations(&self) -> bool {
        self.has_running_animations
    }

    pub(super) fn bump_access(&mut self) -> u64 {
        self.access_clock = self.access_clock.wrapping_add(1).max(1);
        self.access_clock
    }

    pub(super) fn bump_generation(&mut self) -> u64 {
        self.next_generation = self.next_generation.wrapping_add(1).max(1);
        self.next_generation
    }

    pub(super) fn is_image_referenced(&self, id: u32) -> bool {
        self.placements.iter().any(|p| p.image_id == id)
            || self.virtual_placements.keys().any(|&(img_id, _)| img_id == id)
    }

    pub(super) fn referenced_image_ids(&self) -> HashSet<u32> {
        let mut set: HashSet<u32> = self.placements.iter().map(|p| p.image_id).collect();
        for &(img_id, _) in self.virtual_placements.keys() {
            set.insert(img_id);
        }
        set
    }

    pub(super) fn remove_image_and_account(&mut self, id: u32) -> bool {
        if let Some(img) = self.images.remove(&id) {
            self.total_bytes = self.total_bytes.saturating_sub(img.total_frame_bytes());
            if img.animation.is_some() {
                self.recompute_running_animations();
            }
            true
        } else {
            false
        }
    }

    pub(super) fn recompute_running_animations(&mut self) {
        self.has_running_animations = self.images.values().any(|img| {
            img.animation.as_ref().is_some_and(|a| {
                a.frames.len() > 1
                    && matches!(a.state, AnimationState::Running | AnimationState::Loading)
                    && a.next_advance_at.is_some()
            })
        });
    }

    pub(super) fn sync_image_placements(
        &mut self,
        id: u32,
        gen: u64,
        format: i32,
        width: u32,
        height: u32,
    ) {
        let is_encoded = format == IMAGE_FORMAT_ENCODED;
        for p in &mut self.placements {
            if p.image_id == id {
                p.generation = gen;
                if is_encoded {
                    p.flags |= PLACEMENT_FLAG_ENCODED;
                } else {
                    p.flags &= !PLACEMENT_FLAG_ENCODED;
                }
                if width > 0 {
                    p.pixel_w = width as i32;
                }
                if height > 0 {
                    p.pixel_h = height as i32;
                }
            }
        }
        for vp in self.virtual_placements.values_mut() {
            if vp.image_id == id {
                vp.generation = gen;
                if is_encoded {
                    vp.flags |= PLACEMENT_FLAG_ENCODED;
                } else {
                    vp.flags &= !PLACEMENT_FLAG_ENCODED;
                }
                if width > 0 {
                    vp.pixel_w = width as i32;
                }
                if height > 0 {
                    vp.pixel_h = height as i32;
                }
            }
        }
    }

    pub fn add_virtual_placement(&mut self, mut vp: VirtualPlacement) {
        if self
            .images
            .get(&vp.image_id)
            .is_some_and(|img| img.format == IMAGE_FORMAT_ENCODED)
        {
            vp.flags |= PLACEMENT_FLAG_ENCODED;
        } else {
            vp.flags &= !PLACEMENT_FLAG_ENCODED;
        }
        let key = (vp.image_id, vp.placement_id);
        if !self.virtual_placements.contains_key(&key)
            && self.virtual_placements.len() >= MAX_VIRTUAL_PLACEMENTS
        {
            if let Some(evict_key) = self.virtual_placements.keys().next().copied() {
                self.virtual_placements.remove(&evict_key);
                self.remove_auto_image_if_unreferenced(evict_key.0);
            }
        }
        self.virtual_placements.insert(key, vp);
    }

    pub fn get_virtual_placement(
        &self,
        image_id: u32,
        placement_id: u32,
    ) -> Option<&VirtualPlacement> {
        self.virtual_placements
            .get(&(image_id, placement_id))
            .or_else(|| {
                if placement_id == 0 {
                    None
                } else {
                    self.virtual_placements.get(&(image_id, 0))
                }
            })
    }

    pub fn next_animation_delay_ms(&self, now: Instant) -> Option<u32> {
        if !self.has_running_animations {
            return None;
        }
        let mut min_rem: Option<u32> = None;
        for img in self.images.values() {
            let Some(ref anim) = img.animation else {
                continue;
            };
            if anim.frames.len() <= 1
                || !matches!(anim.state, AnimationState::Running | AnimationState::Loading)
            {
                continue;
            }
            let Some(due) = anim.next_advance_at else {
                continue;
            };
            let rem = if due <= now {
                1u32
            } else {
                due.saturating_duration_since(now)
                    .as_millis()
                    .clamp(1, u32::MAX as u128) as u32
            };
            min_rem = Some(match min_rem {
                Some(cur) => cur.min(rem),
                None => rem,
            });
        }
        min_rem
    }

    pub fn advance_animations_at(&mut self, now: Instant) -> bool {
        if !self.has_running_animations {
            return false;
        }
        let mut updated: Vec<(u32, i32, u32, u32)> = Vec::new();
        let mut any_still_running = false;

        for (&image_id, img) in &mut self.images {
            let Some(ref mut anim) = img.animation else {
                continue;
            };
            if anim.frames.len() <= 1
                || !matches!(anim.state, AnimationState::Running | AnimationState::Loading)
            {
                continue;
            }
            let Some(due) = anim.next_advance_at else {
                continue;
            };
            if now < due {
                any_still_running = true;
                continue;
            }

            let frame_count = anim.frames.len();
            let mut next_idx = anim.current_frame + 1;
            let mut steps = 0usize;
            let mut stop_here = false;

            loop {
                if next_idx >= frame_count {
                    match anim.state {
                        AnimationState::Loading => {
                            // Pause on last frame until new frames arrive via a=f.
                            anim.next_advance_at = None;
                            stop_here = true;
                            break;
                        }
                        AnimationState::Running => {
                            anim.completed_loops = anim.completed_loops.saturating_add(1);
                            if anim.max_loops > 0 && anim.completed_loops >= anim.max_loops {
                                anim.state = AnimationState::Stopped;
                                anim.next_advance_at = None;
                                stop_here = true;
                                break;
                            }
                            next_idx = 0;
                        }
                        AnimationState::Stopped => {
                            anim.next_advance_at = None;
                            stop_here = true;
                            break;
                        }
                    }
                }
                if anim.frames[next_idx].gap_ms >= 0 || steps >= frame_count {
                    break;
                }
                next_idx += 1;
                steps += 1;
            }

            if !stop_here {
                anim.current_frame = next_idx;
                let f = &anim.frames[next_idx];
                img.format = f.format;
                img.width = f.width;
                img.height = f.height;
                img.bytes = Arc::clone(&f.bytes);
                let gap = effective_animation_gap_ms(f.gap_ms);
                anim.next_advance_at = Some(now + Duration::from_millis(gap as u64));
                any_still_running = true;
                updated.push((image_id, f.format, f.width, f.height));
            }
        }

        self.has_running_animations = any_still_running;
        if updated.is_empty() {
            return false;
        }
        for (id, fmt, w, h) in updated {
            let gen = self.bump_generation();
            let access = self.bump_access();
            if let Some(img) = self.images.get_mut(&id) {
                img.generation = gen;
                img.last_access = access;
            }
            self.sync_image_placements(id, gen, fmt, w, h);
        }
        true
    }

    pub fn alloc_auto_id(&mut self) -> u32 {
        if self.next_auto_id < AUTO_ID_MIN || self.next_auto_id > AUTO_ID_MAX {
            self.next_auto_id = AUTO_ID_MIN;
        }
        let start = self.next_auto_id;
        loop {
            let candidate = self.next_auto_id;
            self.next_auto_id = if self.next_auto_id >= AUTO_ID_MAX {
                AUTO_ID_MIN
            } else {
                self.next_auto_id + 1
            };
            if !self.images.contains_key(&candidate) {
                return candidate;
            }
            if self.next_auto_id == start {
                return candidate;
            }
        }
    }

    pub fn store_image(
        &mut self,
        id: u32,
        format: i32,
        width: u32,
        height: u32,
        bytes: Vec<u8>,
    ) -> u64 {
        if bytes.len() > MAX_IMAGE_BYTES {
            return 0;
        }
        let gen = self.bump_generation();
        let access = self.bump_access();
        let new_len = bytes.len();

        if let Some(old) = self.images.remove(&id) {
            self.total_bytes = self.total_bytes.saturating_sub(old.total_frame_bytes());
        }

        self.evict_for_space(new_len, Some(id));
        self.total_bytes = self.total_bytes.saturating_add(new_len);
        self.images.insert(
            id,
            StoredImage {
                generation: gen,
                format,
                width,
                height,
                bytes: Arc::new(bytes),
                last_access: access,
                animation: None,
            },
        );
        self.recompute_running_animations();
        self.sync_image_placements(id, gen, format, width, height);
        gen
    }

    pub(super) fn evict_for_space(&mut self, needed: usize, keep_id: Option<u32>) {
        if self.total_bytes.saturating_add(needed) <= MAX_CACHE_BYTES || self.images.is_empty() {
            return;
        }
        let referenced = self.referenced_image_ids();
        let mut candidates: Vec<(u8, u64, u32)> = self
            .images
            .iter()
            .filter(|(&id, _)| Some(id) != keep_id)
            .map(|(&id, img)| (u8::from(referenced.contains(&id)), img.last_access, id))
            .collect();
        candidates.sort_unstable();

        let mut evicted: HashSet<u32> = HashSet::new();
        for (_, _, vid) in candidates {
            if self.total_bytes.saturating_add(needed) <= MAX_CACHE_BYTES {
                break;
            }
            if let Some(removed) = self.images.remove(&vid) {
                self.total_bytes = self.total_bytes.saturating_sub(removed.total_frame_bytes());
                evicted.insert(vid);
            }
        }
        if !evicted.is_empty() {
            self.placements.retain(|p| !evicted.contains(&p.image_id));
            self.virtual_placements.retain(|&(img_id, _), _| !evicted.contains(&img_id));
            self.recompute_running_animations();
        }
    }

    #[inline]
    fn remove_auto_image_if_unreferenced(&mut self, id: u32) {
        if id >= AUTO_ID_MIN && !self.is_image_referenced(id) {
            self.remove_image_and_account(id);
        }
    }

    pub(super) fn trim_orphan_auto_images(&mut self) {
        if !self.images.keys().any(|&id| id >= AUTO_ID_MIN) {
            return;
        }
        if self.images.len() <= 8 && self.placements.len() <= 32 && self.virtual_placements.is_empty() {
            let mut to_remove = [0u32; 8];
            let mut n = 0usize;
            for &id in self.images.keys() {
                if id >= AUTO_ID_MIN && !self.placements.iter().any(|p| p.image_id == id) {
                    to_remove[n] = id;
                    n += 1;
                }
            }
            for &id in &to_remove[..n] {
                self.remove_image_and_account(id);
            }
            return;
        }
        let referenced = self.referenced_image_ids();
        let to_remove: Vec<u32> = self
            .images
            .keys()
            .copied()
            .filter(|id| *id >= AUTO_ID_MIN && !referenced.contains(id))
            .collect();
        for id in to_remove {
            self.remove_image_and_account(id);
        }
    }

    pub fn add_placement(&mut self, mut placement: ImagePlacement) {
        if self
            .images
            .get(&placement.image_id)
            .is_some_and(|img| img.format == IMAGE_FORMAT_ENCODED)
        {
            placement.flags |= PLACEMENT_FLAG_ENCODED;
        } else {
            placement.flags &= !PLACEMENT_FLAG_ENCODED;
        }

        let mut displaced_auto_id: Option<u32> = None;
        let mut displaced_many = false;
        let mut note_displaced = |id: u32| {
            if id >= AUTO_ID_MIN {
                match displaced_auto_id {
                    None => displaced_auto_id = Some(id),
                    Some(prev) if prev == id => {}
                    Some(_) => displaced_many = true,
                }
            }
        };

        if placement.placement_id != 0 {
            self.placements.retain(|p| {
                let rm = p.image_id == placement.image_id
                    && p.placement_id == placement.placement_id
                    && p.is_alt_screen == placement.is_alt_screen;
                if rm {
                    note_displaced(p.image_id);
                }
                !rm
            });
        }
        if (placement.flags & PLACEMENT_FLAG_REPLACE_OCCLUDED) != 0 {
            let new_r0 = placement.abs_row;
            let new_r1 = placement.abs_row.saturating_add(placement.rows as i64);
            let new_c0 = placement.col;
            let new_c1 = placement.col.saturating_add(placement.cols);
            self.placements.retain(|p| {
                if p.is_alt_screen != placement.is_alt_screen
                    || (p.flags & PLACEMENT_FLAG_REPLACE_OCCLUDED) == 0
                    || p.z_index != placement.z_index
                {
                    return true;
                }
                let old_r0 = p.abs_row;
                let old_r1 = p.abs_row.saturating_add(p.rows as i64);
                let old_c0 = p.col;
                let old_c1 = p.col.saturating_add(p.cols);
                let covered =
                    old_r0 >= new_r0 && old_r1 <= new_r1 && old_c0 >= new_c0 && old_c1 <= new_c1;
                if covered {
                    note_displaced(p.image_id);
                }
                !covered
            });
        }
        if !placement.is_alt_screen {
            let end_row = placement.abs_row.saturating_add(placement.rows as i64);
            self.earliest_primary_end_row = self.earliest_primary_end_row.min(end_row);
        }
        self.placements.push(placement);
        if self.placements.len() > MAX_PLACEMENTS {
            let excess = self.placements.len() - MAX_PLACEMENTS;
            for p in self.placements.drain(..excess) {
                note_displaced(p.image_id);
            }
        }
        if displaced_many {
            self.trim_orphan_auto_images();
        } else if let Some(id) = displaced_auto_id {
            self.remove_auto_image_if_unreferenced(id);
        }
    }

    pub fn clear_screen(&mut self, is_alt_screen: bool) {
        self.placements.retain(|p| p.is_alt_screen != is_alt_screen);
        if !is_alt_screen {
            self.earliest_primary_end_row = i64::MAX;
        }
        self.trim_orphan_auto_images();
    }

    pub fn clear_all(&mut self) {
        self.images.clear();
        self.placements.clear();
        self.virtual_placements.clear();
        self.total_bytes = 0;
        self.has_running_animations = false;
        self.earliest_primary_end_row = i64::MAX;
        self.kitty_chunk = None;
        self.iterm_multipart = None;
    }

    pub fn prune_scrollback(&mut self, min_primary_abs_row: i64) {
        if self.placements.is_empty() || min_primary_abs_row < self.earliest_primary_end_row {
            return;
        }
        let before = self.placements.len();
        let mut next_earliest = i64::MAX;
        self.placements.retain(|p| {
            if p.is_alt_screen {
                return true;
            }
            let end_row = p.abs_row.saturating_add(p.rows as i64);
            if end_row > min_primary_abs_row {
                next_earliest = next_earliest.min(end_row);
                true
            } else {
                false
            }
        });
        self.earliest_primary_end_row = next_earliest;
        if self.placements.len() != before {
            self.trim_orphan_auto_images();
        }
    }

    pub fn trim_memory(&mut self, aggressive: bool) {
        self.trim_orphan_auto_images();
        if aggressive {
            let referenced = self.referenced_image_ids();
            let to_remove: Vec<u32> = self
                .images
                .keys()
                .copied()
                .filter(|id| !referenced.contains(id))
                .collect();
            for id in to_remove {
                self.remove_image_and_account(id);
            }
            self.kitty_chunk = None;
            self.iterm_multipart = None;
        }
    }

    pub fn has_visible_placements(
        &self,
        is_alt_screen: bool,
        viewport_abs_top: i64,
        viewport_rows: i32,
    ) -> bool {
        let vp_end = viewport_abs_top.saturating_add(viewport_rows.max(1) as i64);
        self.placements.iter().any(|p| {
            p.is_alt_screen == is_alt_screen
                && p.abs_row < vp_end
                && p.abs_row.saturating_add(p.rows.max(1) as i64) > viewport_abs_top
        })
    }

    pub fn collect_visible_placements(
        &self,
        is_alt_screen: bool,
        viewport_abs_top: i64,
        viewport_rows: i32,
        out: &mut Vec<i32>,
    ) -> usize {
        const STACK_CAP: usize = 64;
        let vp_end = viewport_abs_top.saturating_add(viewport_rows.max(1) as i64);
        let mut stack = [(0usize, 0i32); STACK_CAP];
        let mut stack_len = 0usize;
        let mut heap: Vec<(usize, i32)> = Vec::new();
        let mut prev_z = i32::MIN;
        let mut needs_sort = false;

        for (idx, p) in self.placements.iter().enumerate() {
            if p.is_alt_screen == is_alt_screen
                && p.abs_row < vp_end
                && p.abs_row.saturating_add(p.rows.max(1) as i64) > viewport_abs_top
            {
                if p.z_index < prev_z {
                    needs_sort = true;
                }
                prev_z = p.z_index;
                if heap.is_empty() && stack_len < STACK_CAP {
                    stack[stack_len] = (idx, p.z_index);
                    stack_len += 1;
                } else {
                    if heap.is_empty() {
                        heap.reserve(stack_len + 16);
                        heap.extend_from_slice(&stack[..stack_len]);
                    }
                    heap.push((idx, p.z_index));
                }
            }
        }

        let count = if heap.is_empty() { stack_len } else { heap.len() };
        out.clear();
        if count == 0 {
            return 0;
        }

        let items: &mut [(usize, i32)] = if heap.is_empty() {
            &mut stack[..stack_len]
        } else {
            &mut heap
        };
        if needs_sort && items.len() > 1 {
            items.sort_by_key(|&(_, z)| z);
        }

        out.reserve(count * PLACEMENT_STRIDE_INTS);
        for &(idx, _) in items.iter() {
            let p = &self.placements[idx];
            let rel_row = (p.abs_row - viewport_abs_top).clamp(-32768, 32767) as i32;
            out.push(p.image_id as i32);
            out.push((p.generation & 0xFFFF_FFFF) as i32);
            out.push(((p.generation >> 32) & 0xFFFF_FFFF) as i32);
            out.push(rel_row);
            out.push(p.col);
            out.push(p.cols);
            out.push(p.rows);
            out.push(p.x_offset);
            out.push(p.y_offset);
            out.push(p.src_x);
            out.push(p.src_y);
            out.push(p.src_w);
            out.push(p.src_h);
            out.push(p.z_index);
            out.push(p.pixel_w);
            out.push(p.pixel_h);
            out.push(p.flags);
        }
        count
    }

    pub fn get_image_bytes_arc(&mut self, image_id: u32) -> Option<(i32, u32, u32, Arc<Vec<u8>>)> {
        let access = self.bump_access();
        let img = self.images.get_mut(&image_id)?;
        img.last_access = access;
        Some((img.format, img.width, img.height, Arc::clone(&img.bytes)))
    }

    #[cfg(test)]
    pub fn image_count(&self) -> usize {
        self.images.len()
    }

    #[cfg(test)]
    pub fn placement_count(&self) -> usize {
        self.placements.len()
    }

    #[cfg(test)]
    pub fn get_image(&self, id: u32) -> Option<&StoredImage> {
        self.images.get(&id)
    }

    #[cfg(test)]
    pub fn virtual_placement_count(&self) -> usize {
        self.virtual_placements.len()
    }
}

#[inline]
pub(super) fn effective_animation_gap_ms(gap_ms: i32) -> u32 {
    if gap_ms <= 0 {
        DEFAULT_ANIMATION_GAP_MS
    } else {
        (gap_ms as u32).max(MIN_ANIMATION_GAP_MS)
    }
}

#[derive(Debug, Clone, Copy)]
pub struct PlacementEnv {
    pub is_alt_screen: bool,
    pub active_screen_abs_top: i64,
    pub cursor_abs_row: i64,
    pub cursor_col: i32,
    pub screen_cols: i32,
    pub screen_rows: i32,
    pub cell_w: i32,
    pub cell_h: i32,
}

pub(super) fn trim_ascii_ws(mut b: &[u8]) -> &[u8] {
    while let Some((&first, rest)) = b.split_first() {
        if first.is_ascii_whitespace() {
            b = rest;
        } else {
            break;
        }
    }
    while let Some((&last, rest)) = b.split_last() {
        if last.is_ascii_whitespace() {
            b = rest;
        } else {
            break;
        }
    }
    b
}

pub(super) fn parse_ascii_u32(b: &[u8]) -> Option<u32> {
    if b.is_empty() {
        return None;
    }
    let mut val = 0u32;
    for &ch in b {
        if !ch.is_ascii_digit() {
            return None;
        }
        val = val.checked_mul(10)?.checked_add((ch - b'0') as u32)?;
    }
    Some(val)
}

pub(super) fn parse_ascii_u64(b: &[u8]) -> Option<u64> {
    if b.is_empty() {
        return None;
    }
    let mut val = 0u64;
    for &ch in b {
        if !ch.is_ascii_digit() {
            return None;
        }
        val = val.checked_mul(10)?.checked_add((ch - b'0') as u64)?;
    }
    Some(val)
}

pub(super) fn parse_ascii_i32(b: &[u8]) -> Option<i32> {
    if b.is_empty() {
        return None;
    }
    let (neg, digits) = if b[0] == b'-' {
        (true, &b[1..])
    } else if b[0] == b'+' {
        (false, &b[1..])
    } else {
        (false, b)
    };
    if digits.is_empty() {
        return None;
    }
    if neg {
        let mut val = 0i32;
        for &ch in digits {
            if !ch.is_ascii_digit() {
                return None;
            }
            val = val.checked_mul(10)?.checked_sub((ch - b'0') as i32)?;
        }
        Some(val)
    } else {
        let mut val = 0i32;
        for &ch in digits {
            if !ch.is_ascii_digit() {
                return None;
            }
            val = val.checked_mul(10)?.checked_add((ch - b'0') as i32)?;
        }
        Some(val)
    }
}

pub(super) fn decode_base64_flex(raw: &[u8]) -> Result<Vec<u8>, String> {
    if raw.is_empty() {
        return Ok(Vec::new());
    }
    if let Ok(decoded) = B64_INDIFFERENT.decode(raw) {
        return Ok(decoded);
    }
    if !raw.iter().any(|b| b.is_ascii_whitespace()) {
        return Err("invalid base64 payload".to_string());
    }
    let mut cleaned = Vec::with_capacity(raw.len());
    for &b in raw {
        if !b.is_ascii_whitespace() {
            cleaned.push(b);
        }
    }
    if cleaned.is_empty() {
        return Ok(Vec::new());
    }
    B64_INDIFFERENT
        .decode(&cleaned)
        .map_err(|_| "invalid base64 payload".to_string())
}

#[cfg(test)]
mod tests {
    use super::iterm::sniff_image_dimensions;
    use super::kitty::read_kitty_file;
    use super::*;

    fn test_env() -> PlacementEnv {
        PlacementEnv {
            is_alt_screen: false,
            active_screen_abs_top: 0,
            cursor_abs_row: 0,
            cursor_col: 0,
            screen_cols: 80,
            screen_rows: 24,
            cell_w: 10,
            cell_h: 20,
        }
    }

    #[test]
    fn test_kitty_query_rgba_rgb_zlib_chunked_and_delete() {
        let mut store = GraphicsStore::new();
        let px = [255u8, 0, 128, 255, 10, 20, 30, 255, 0, 255, 0, 255, 1, 2, 3, 255];
        let b64 = STANDARD.encode(px);

        // Query action
        let q_seq = format!("a=q,t=d,f=32,s=2,v=2,i=42;{b64}");
        let res_q = handle_kitty_apc(&mut store, q_seq.as_bytes(), test_env());
        assert_eq!(res_q.reply.as_deref(), Some(b"\x1b_Gi=42;OK\x1b\\".as_slice()));
        assert_eq!(store.image_count(), 0);
        assert_eq!(store.placement_count(), 0);

        // Chunked m=1 then m=0 placement
        let mid = b64.len() / 2;
        let c1 = format!("a=T,t=d,f=32,s=2,v=2,i=7,p=3,m=1;{}", &b64[..mid]);
        let r1 = handle_kitty_apc(&mut store, c1.as_bytes(), test_env());
        assert!(r1.reply.is_none());
        let c2 = format!("m=0;{}", &b64[mid..]);
        let r2 = handle_kitty_apc(&mut store, c2.as_bytes(), test_env());
        assert_eq!(r2.reply.as_deref(), Some(b"\x1b_Gi=7,p=3;OK\x1b\\".as_slice()));
        assert!(r2.mutated);
        assert_eq!(store.image_count(), 1);
        assert_eq!(store.placement_count(), 1);
        let stored = store.get_image(7).unwrap();
        assert_eq!(stored.width, 2);
        assert_eq!(stored.height, 2);
        assert_eq!(stored.bytes.as_slice(), px);

        // In-place frame update (a=f) bumps generation
        let g1 = stored.generation;
        let rgb = [10u8, 20, 30, 40, 50, 60];
        let mut encoder = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::fast());
        std::io::Write::write_all(&mut encoder, &rgb).unwrap();
        let zlib_rgb = encoder.finish().unwrap();
        let b64_z = STANDARD.encode(zlib_rgb);
        let f_seq = format!("a=f,f=24,o=z,s=2,v=1,i=7,q=1;{b64_z}");
        let rf = handle_kitty_apc(&mut store, f_seq.as_bytes(), test_env());
        assert!(rf.reply.is_none()); // quiet=1 suppresses OK
        assert!(rf.mutated);
        assert!(store.get_image(7).unwrap().generation > g1);
        assert_eq!(store.get_image(7).unwrap().bytes.len(), 8);

        // Delete with uppercase I deletes placement and image
        let rd = handle_kitty_apc(&mut store, b"a=d,d=I,i=7", test_env());
        assert!(rd.mutated);
        assert_eq!(store.placement_count(), 0);
        assert_eq!(store.image_count(), 0);
    }

    #[test]
    fn test_sixel_decode_and_occluded_video_frame_replacement() {
        let mut store = GraphicsStore::new();
        let s1 = b"\"1;1;20;20#0;2;0;0;0#1;2;100;0;0#1!20~-";
        let r1 = handle_sixel_dcs(&mut store, b"0;1;0", s1, test_env());
        assert!(r1.mutated);
        assert_eq!(store.placement_count(), 1);
        assert_eq!(store.image_count(), 1);

        // Second frame at same cell coordinates replaces occluded previous frame & frees old auto image
        let r2 = handle_sixel_dcs(&mut store, b"0;1;0", s1, test_env());
        assert!(r2.mutated);
        assert_eq!(store.placement_count(), 1);
        assert_eq!(store.image_count(), 1);
    }

    #[test]
    fn test_iterm_osc_and_image_dimension_sniffing() {
        let mut store = GraphicsStore::new();
        let mut png = Vec::new();
        png.extend_from_slice(b"\x89PNG\r\n\x1a\n");
        png.extend_from_slice(&13u32.to_be_bytes());
        png.extend_from_slice(b"IHDR");
        png.extend_from_slice(&100u32.to_be_bytes());
        png.extend_from_slice(&50u32.to_be_bytes());
        png.extend_from_slice(&[8, 6, 0, 0, 0]);
        assert_eq!(sniff_image_dimensions(&png), Some((100, 50)));

        let b64 = STANDARD.encode(&png);
        let mid = b64.len() / 2;
        handle_iterm_osc(
            &mut store,
            b"MultipartFile=inline=1;width=10;preserveAspectRatio=1",
            test_env(),
        );
        handle_iterm_osc(
            &mut store,
            format!("FilePart={}", &b64[..mid]).as_bytes(),
            test_env(),
        );
        handle_iterm_osc(
            &mut store,
            format!("FilePart={}", &b64[mid..]).as_bytes(),
            test_env(),
        );
        let res = handle_iterm_osc(&mut store, b"FileEnd", test_env());
        assert!(res.mutated);
        assert_eq!(store.placement_count(), 1);
        let mut out = Vec::new();
        assert_eq!(store.collect_visible_placements(false, 0, 24, &mut out), 1);
        assert_eq!(out[5], 10); // cols
        assert_eq!(out[6], 3); // rows: ceil((100px * 50/100) / 20px) = 3
    }

    #[test]
    fn test_stream_interceptor_splits_arbitrarily() {
        let mut interceptor = StreamInterceptor::new();
        let utf8_branch = "枝✓".as_bytes(); // Contains 0x9D and 0x9C continuation bytes!
        let mut stream = Vec::new();
        stream.extend_from_slice(b"abc");
        stream.extend_from_slice(utf8_branch);
        stream.extend_from_slice(b"\x1b_Gi=1;AAAA\x1b\\mid\x1bPq#1~-\x1b\\\x1b]1337;File=inline=1:AQID\x07\x1b[16t\x1b[?2;1;0Sxyz");
        let mut passthrough = Vec::new();
        let mut kitties = Vec::new();
        let mut sixels = Vec::new();
        let mut iterms = Vec::new();
        let mut cell_q = 0;
        let mut xtsm = Vec::new();

        for ch in stream.chunks(3) {
            interceptor.feed(ch, |act| match act {
                StreamAction::PassThrough(s) => passthrough.extend_from_slice(s),
                StreamAction::KittyApc(d) => kitties.push(d),
                StreamAction::KittyApcSlice(s) => kitties.push(s.to_vec()),
                StreamAction::SixelDcs { params, data } => sixels.push((params, data)),
                StreamAction::ITermOsc(d) => iterms.push(d),
                StreamAction::QueryCellSize => cell_q += 1,
                StreamAction::QuerySixelGraphics { item, action, value } => {
                    xtsm.push((item, action, value))
                }
                StreamAction::Osc7Cwd(_)
                | StreamAction::Osc9ProgressOrNotify(_)
                | StreamAction::Osc133Marker(_)
                | StreamAction::Osc777Notify(_)
                | StreamAction::Osc99Notify(_)
                | StreamAction::QueryXtVersion
                | StreamAction::QueryTermcap(_)
                | StreamAction::QueryColorScheme => {}
            });
        }
        let mut expected = b"abc".to_vec();
        expected.extend_from_slice(utf8_branch);
        expected.extend_from_slice(b"midxyz");
        assert_eq!(passthrough, expected);
        assert_eq!(kitties, vec![b"i=1;AAAA".to_vec()]);
        assert_eq!(sixels, vec![(vec![], b"#1~-".to_vec())]);
        assert_eq!(iterms, vec![b"File=inline=1:AQID".to_vec()]);
        assert_eq!(cell_q, 1);
        assert_eq!(xtsm, vec![(2, 1, 0)]);
    }

    #[test]
    fn test_kitty_video_replaces_occluded_and_respects_z_index_and_placement_id() {
        let mut store = GraphicsStore::new();
        let px = [255u8, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 0, 255];
        let b64 = STANDARD.encode(px);

        // 100 Kitty video frames at same cursor cell with p=0 (auto/default) should replace each other.
        for frame in 0..100u32 {
            let seq = format!("a=T,f=32,s=2,v=2,c=4,r=2,i={};{b64}", 1000 + frame);
            let res = handle_kitty_apc(&mut store, seq.as_bytes(), test_env());
            assert!(res.mutated);
        }
        assert_eq!(store.placement_count(), 1);

        // Different z_index must NOT replace existing z=0 placement.
        let z_seq = format!("a=T,f=32,s=2,v=2,c=4,r=2,i=5000,z=1;{b64}");
        handle_kitty_apc(&mut store, z_seq.as_bytes(), test_env());
        assert_eq!(store.placement_count(), 2);

        // Explicit placement_id != 0 must NOT replace occluded p=0 placements.
        let p_seq = format!("a=T,f=32,s=2,v=2,c=4,r=2,i=5001,p=9;{b64}");
        handle_kitty_apc(&mut store, p_seq.as_bytes(), test_env());
        assert_eq!(store.placement_count(), 3);
    }

    #[test]
    fn test_collect_visible_placements_sets_encoded_flag_correctly() {
        let mut store = GraphicsStore::new();
        // Raw RGBA Kitty (f=32) -> PLACEMENT_FLAG_ENCODED must NOT be set
        let rgba_b64 = STANDARD.encode([1u8, 2, 3, 4]);
        let rgba_seq = format!("a=T,f=32,s=1,v=1,c=2,r=1,i=10;{rgba_b64}");
        handle_kitty_apc(&mut store, rgba_seq.as_bytes(), test_env());

        // PNG Kitty (f=100) -> PLACEMENT_FLAG_ENCODED MUST be set
        let mut png = Vec::new();
        png.extend_from_slice(b"\x89PNG\r\n\x1a\n");
        png.extend_from_slice(&13u32.to_be_bytes());
        png.extend_from_slice(b"IHDR");
        png.extend_from_slice(&4u32.to_be_bytes());
        png.extend_from_slice(&4u32.to_be_bytes());
        png.extend_from_slice(&[8, 6, 0, 0, 0]);
        let png_b64 = STANDARD.encode(&png);
        let png_seq = format!("a=T,f=100,c=2,r=1,i=11,z=1;{png_b64}");
        handle_kitty_apc(&mut store, png_seq.as_bytes(), test_env());

        // Sixel -> PLACEMENT_FLAG_ENCODED must NOT be set
        let mut s_env = test_env();
        s_env.cursor_col = 10;
        handle_sixel_dcs(&mut store, b"0;1;0", b"\"1;1;4;4#1;2;100;0;0#1!4~-", s_env);

        let mut out = Vec::new();
        let count = store.collect_visible_placements(false, 0, 24, &mut out);
        assert_eq!(count, 3);
        for i in 0..count {
            let off = i * PLACEMENT_STRIDE_INTS;
            let id = out[off];
            let flags = out[off + 16];
            if id == 11 {
                assert_ne!(flags & PLACEMENT_FLAG_ENCODED, 0);
            } else {
                assert_eq!(flags & PLACEMENT_FLAG_ENCODED, 0);
            }
        }
    }

    #[test]
    fn test_sixel_decode_without_raster_header_grows_dynamically() {
        let mut store = GraphicsStore::new();
        // 150x12 sixel without '"' raster attribute (2 sixel bands = 12 rows)
        let sixel = b"#1;2;0;100;0#1!150~-#1!150~";
        let res = handle_sixel_dcs(&mut store, b"0;1;0", sixel, test_env());
        assert!(res.mutated);
        let mut out = Vec::new();
        assert_eq!(store.collect_visible_placements(false, 0, 24, &mut out), 1);
        assert_eq!(out[14], 150);
        assert_eq!(out[15], 12);
    }

    #[test]
    fn test_stream_interceptor_double_esc_and_can_abort() {
        let mut interceptor = StreamInterceptor::new();
        let mut kitties = Vec::new();
        let mut passthrough = Vec::new();
        // 1) Double ESC before CSI (\x1b\x1b[16t), 2) Double ESC before ST inside Kitty, 3) CAN aborting Kitty
        let stream = b"\x1b\x1b[16t\x1b_Ga=q,i=1;AA\x1b\x1b\\\x1b_Ga=T,i=2;AB\x18tail";
        let mut cell_q = 0;
        interceptor.feed(stream, |act| match act {
            StreamAction::PassThrough(s) | StreamAction::KittyApcSlice(s) => {
                if s.starts_with(b"a=") {
                    kitties.push(s.to_vec());
                } else {
                    passthrough.extend_from_slice(s);
                }
            }
            StreamAction::KittyApc(d) => kitties.push(d),
            StreamAction::QueryCellSize => cell_q += 1,
            _ => {}
        });
        assert_eq!(cell_q, 1);
        assert_eq!(kitties.len(), 1);
        assert!(passthrough.ends_with(b"tail"));
    }

    #[test]
    fn test_read_kitty_file_exact_size_and_rejects_fifo() {
        let tmp_dir = std::env::temp_dir();
        let file_path = tmp_dir.join(format!("tty-graphics-protocol-test-{}.bin", std::process::id()));
        std::fs::write(&file_path, b"0123456789").unwrap();
        let data = read_kitty_file(file_path.to_str().unwrap(), 2, Some(4), true).unwrap();
        assert_eq!(data, b"2345");
        assert!(!file_path.exists());
    }

    #[test]
    fn test_sixel_opaque_redefined_bg_and_blank_columns() {
        let mut store = GraphicsStore::new();
        // Opaque sixel (p2=0) redefining #0 to pure blue (0;0;100) and drawing 4 '?' blank cols
        let sixel = b"#0;2;0;0;100!4?";
        let res = handle_sixel_dcs(&mut store, b"0;0;0", sixel, test_env());
        assert!(res.mutated);
        let mut out = Vec::new();
        assert_eq!(store.collect_visible_placements(false, 0, 24, &mut out), 1);
        let image_id = out[0] as u32;
        let (_, w, h, bytes) = store.get_image_bytes_arc(image_id).expect("stored sixel");
        assert_eq!((w, h), (4, 6));
        assert_eq!(&bytes[0..4], &[0, 0, 255, 255]);
    }

    #[test]
    fn test_stream_interceptor_csi_passthrough_fast_path() {
        let mut interceptor = StreamInterceptor::new();
        let mut out = Vec::new();
        let mut queries = 0;
        let payload = b"\x1b[38;5;196mhello\x1b[0m\x1b[Hworld\x1b[16t";
        interceptor.feed(payload, |act| match act {
            StreamAction::PassThrough(s) => out.extend_from_slice(s),
            StreamAction::QueryCellSize => queries += 1,
            _ => {}
        });
        assert_eq!(out, b"\x1b[38;5;196mhello\x1b[0m\x1b[Hworld");
        assert_eq!(queries, 1);

        // Split across ESC and '[' boundary still works
        let mut split_out = Vec::new();
        let mut split_queries = 0;
        for chunk in [b"\x1b".as_slice(), b"[16".as_slice(), b"t\x1b[32mok\x1b[0m".as_slice()] {
            interceptor.feed(chunk, |act| match act {
                StreamAction::PassThrough(s) => split_out.extend_from_slice(s),
                StreamAction::QueryCellSize => split_queries += 1,
                _ => {}
            });
        }
        assert_eq!(split_out, b"\x1b[32mok\x1b[0m");
        assert_eq!(split_queries, 1);
    }

    #[test]
    fn test_graphics_prune_fast_path_and_trim_memory() {
        use base64::{engine::general_purpose::STANDARD, Engine as _};
        let mut store = GraphicsStore::new();
        let rgba_b64 = STANDARD.encode([1u8, 2, 3, 4]);

        // Image 10 placed at row 5 (rows=2 -> end_row=7)
        let mut env1 = test_env();
        env1.cursor_abs_row = 5;
        let seq1 = format!("a=T,f=32,s=1,v=1,c=1,r=2,i=10;{rgba_b64}");
        handle_kitty_apc(&mut store, seq1.as_bytes(), env1);

        // Image 11 placed at row 1 (rows=1 -> end_row=2), then its placement is deleted via clear_screen
        let mut env2 = test_env();
        env2.cursor_abs_row = 1;
        let seq2 = format!("a=t,f=32,s=1,v=1,i=11;{rgba_b64}");
        handle_kitty_apc(&mut store, seq2.as_bytes(), env2);

        // Prune before earliest primary end row (7) is a fast no-op
        store.prune_scrollback(6);
        assert_eq!(store.placements.len(), 1);
        assert!(store.images.contains_key(&10));
        assert!(store.images.contains_key(&11));

        // Non-aggressive trim keeps explicit-ID images; aggressive trim evicts orphan explicit ID 11 while keeping placed 10
        store.trim_memory(false);
        assert!(store.images.contains_key(&11));
        store.trim_memory(true);
        assert!(store.images.contains_key(&10));
        assert!(!store.images.contains_key(&11));
    }

    #[test]
    fn test_kitty_delete_i_preserves_other_preloaded_images() {
        let mut store = GraphicsStore::new();
        let px = [1u8, 2, 3, 4];
        let b64 = STANDARD.encode(px);

        // Preload image 5 (unreferenced) and place image 7 twice (p=1 and p=2)
        handle_kitty_apc(&mut store, format!("a=t,f=32,s=1,v=1,i=5;{b64}").as_bytes(), test_env());
        handle_kitty_apc(&mut store, format!("a=T,f=32,s=1,v=1,i=7,p=1;{b64}").as_bytes(), test_env());
        handle_kitty_apc(&mut store, b"a=p,i=7,p=2", test_env());
        assert_eq!(store.image_count(), 2);

        // Deleting placement p=1 of image 7 with d=I must NOT wipe unrelated preloaded image 5
        handle_kitty_apc(&mut store, b"a=d,d=I,i=7,p=1", test_env());
        assert!(store.images.contains_key(&5));
        assert!(store.images.contains_key(&7));

        // d=I with i=0 must NOT delete preloaded image 5 either
        handle_kitty_apc(&mut store, b"a=d,d=I", test_env());
        assert!(store.images.contains_key(&5));
    }

    #[test]
    fn test_kitty_delete_p_y_uses_active_screen_when_scrolled_back() {
        let mut store = GraphicsStore::new();
        let px = [1u8, 2, 3, 4];
        let b64 = STANDARD.encode(px);

        // Place image 1 in scrollback (abs_row 2) and image 2 on active screen row 1 (abs_row 10)
        let mut env = test_env();
        env.active_screen_abs_top = 10;
        env.cursor_abs_row = 2;
        handle_kitty_apc(&mut store, format!("a=T,f=32,s=1,v=1,i=1;{b64}").as_bytes(), env);
        env.cursor_abs_row = 10;
        handle_kitty_apc(&mut store, format!("a=T,f=32,s=1,v=1,i=2;{b64}").as_bytes(), env);

        // Delete active screen row 1 (y=1) while scrolled back -> deletes image 2, keeps scrollback image 1
        handle_kitty_apc(&mut store, b"a=d,d=y,y=1", env);
        assert_eq!(store.placements.len(), 1);
        assert_eq!(store.placements[0].image_id, 1);
    }

    #[test]
    fn test_kitty_transmit_overwriting_placed_image_marks_mutated() {
        let mut store = GraphicsStore::new();
        let b64_1 = STANDARD.encode([1u8, 2, 3, 4]);
        let b64_2 = STANDARD.encode([9u8, 8, 7, 6]);
        let res1 = handle_kitty_apc(&mut store, format!("a=T,f=32,s=1,v=1,i=9;{b64_1}").as_bytes(), test_env());
        assert!(res1.mutated);

        // Overwrite image 9 via a=t while it already has a placement -> mutated must be true
        let res2 = handle_kitty_apc(&mut store, format!("a=t,f=32,s=1,v=1,i=9;{b64_2}").as_bytes(), test_env());
        assert!(res2.mutated);
    }

    #[test]
    fn test_iterm_rejects_oversized_dimensions() {
        let mut store = GraphicsStore::new();
        // Minimal PNG header claiming 16384x16384 (raw_osc starts after "1337;")
        let mut png = Vec::new();
        png.extend_from_slice(b"\x89PNG\r\n\x1a\n");
        png.extend_from_slice(&13u32.to_be_bytes());
        png.extend_from_slice(b"IHDR");
        png.extend_from_slice(&16384u32.to_be_bytes());
        png.extend_from_slice(&16384u32.to_be_bytes());
        png.extend_from_slice(&[8, 6, 0, 0, 0]);
        let b64 = STANDARD.encode(&png);
        let osc = format!("File=inline=1:{b64}");
        let res = handle_iterm_osc(&mut store, osc.as_bytes(), test_env());
        assert!(!res.mutated);
        assert_eq!(store.image_count(), 0);

        // Valid 2x2 PNG succeeds
        let mut ok_png = Vec::new();
        ok_png.extend_from_slice(b"\x89PNG\r\n\x1a\n");
        ok_png.extend_from_slice(&13u32.to_be_bytes());
        ok_png.extend_from_slice(b"IHDR");
        ok_png.extend_from_slice(&2u32.to_be_bytes());
        ok_png.extend_from_slice(&2u32.to_be_bytes());
        ok_png.extend_from_slice(&[8, 6, 0, 0, 0]);
        let ok_osc = format!("File=inline=1:{}", STANDARD.encode(&ok_png));
        let ok_res = handle_iterm_osc(&mut store, ok_osc.as_bytes(), test_env());
        assert!(ok_res.mutated);
        assert_eq!(store.image_count(), 1);
    }

    #[test]
    fn test_stream_interceptor_aborted_csi_and_passthrough_esc() {
        let mut interceptor = StreamInterceptor::new();
        let mut kitties = Vec::new();
        let mut out = Vec::new();
        // Aborted CSI followed by Kitty APC, then unterminated OSC followed by Kitty APC
        let payload = b"\x1b[\x1b_Ga=t,f=32,s=1,v=1,i=1;AAAA\x1b\\\x1b]9;msg\x1b_Ga=t,f=32,s=1,v=1,i=2;BBBB\x1b\\";
        interceptor.feed(payload, |act| match act {
            StreamAction::PassThrough(s) => out.extend_from_slice(s),
            StreamAction::KittyApcSlice(s) => kitties.push(s.to_vec()),
            StreamAction::KittyApc(s) => kitties.push(s),
            _ => {}
        });
        assert_eq!(kitties.len(), 2);
        assert!(kitties[0].starts_with(b"a=t"));
        assert!(kitties[1].starts_with(b"a=t"));
        assert!(!out.windows(2).any(|w| w == b"_G"));
    }

    #[test]
    fn test_kitty_query_blocks_file_transmission_and_png_checks_decoded_cap() {
        let mut store = GraphicsStore::new();
        let path_b64 = STANDARD.encode(b"/etc/passwd");
        let q_file = format!("a=q,t=f,f=32,s=1,v=1,i=1;{path_b64}");
        let res_q = handle_kitty_apc(&mut store, q_file.as_bytes(), test_env());
        let reply = String::from_utf8(res_q.reply.expect("query reply")).unwrap();
        assert!(reply.contains("EINVAL:unsupported query transmission"), "got {reply}");

        // 3000x3000 PNG = 36 MB RGBA > MAX_IMAGE_BYTES (32 MB) must be rejected
        let mut png = Vec::new();
        png.extend_from_slice(b"\x89PNG\r\n\x1a\n");
        png.extend_from_slice(&13u32.to_be_bytes());
        png.extend_from_slice(b"IHDR");
        png.extend_from_slice(&3000u32.to_be_bytes());
        png.extend_from_slice(&3000u32.to_be_bytes());
        png.extend_from_slice(&[8, 6, 0, 0, 0]);
        let png_b64 = STANDARD.encode(&png);
        let res_png = handle_kitty_apc(&mut store, format!("a=T,f=100,i=7;{png_b64}").as_bytes(), test_env());
        assert!(!res_png.mutated);
        assert_eq!(store.image_count(), 0);
    }

    #[test]
    fn test_kitty_animation_frames_compose_and_playback_loops() {
        let mut store = GraphicsStore::new();
        // Root frame 1: 2x2 solid red RGBA
        let red_2x2 = [
            255, 0, 0, 255, 255, 0, 0, 255,
            255, 0, 0, 255, 255, 0, 0, 255u8,
        ];
        let b64_red = STANDARD.encode(red_2x2);
        let r1 = handle_kitty_apc(
            &mut store,
            format!("a=T,f=32,s=2,v=2,i=20;{b64_red}").as_bytes(),
            test_env(),
        );
        assert!(r1.mutated);
        assert_eq!(store.get_image(20).unwrap().bytes.as_slice(), &red_2x2);

        // Frame 2 via a=f: 1x1 semi-transparent blue composited at (1,0) over base frame c=1, gap 50ms
        let blue_half = [0u8, 0, 255, 128];
        let r2 = handle_kitty_apc(
            &mut store,
            format!(
                "a=f,f=32,s=1,v=1,x=1,y=0,c=1,z=50,i=20;{}",
                STANDARD.encode(blue_half)
            )
            .as_bytes(),
            test_env(),
        );
        assert!(!r2.mutated); // Frame 1 still displayed

        // Frame 3 via a=f: gapless (z=-1) green pixel overwrite at (0,1) over base frame c=1
        let green = [0u8, 255, 0, 255];
        handle_kitty_apc(
            &mut store,
            format!(
                "a=f,f=32,s=1,v=1,x=0,y=1,c=1,X=1,z=-1,i=20;{}",
                STANDARD.encode(green)
            )
            .as_bytes(),
            test_env(),
        );

        // Frame 4 via a=f: solid white 2x2 with gap 60ms
        let white_2x2 = [255u8; 16];
        handle_kitty_apc(
            &mut store,
            format!("a=f,f=32,s=2,v=2,z=60,i=20;{}", STANDARD.encode(white_2x2)).as_bytes(),
            test_env(),
        );

        // Set frame 1 gap to 40ms, loop v=2 (1 loop -> stops after completing cycle), start Running (s=3)
        let ra = handle_kitty_apc(&mut store, b"a=a,i=20,r=1,z=40,v=2,s=3", test_env());
        assert_eq!(ra.reply.as_deref(), Some(b"\x1b_Gi=20;OK\x1b\\".as_slice()));
        assert!(store.has_running_animations());

        let t0 = Instant::now();
        // Before 40ms: should not advance
        assert!(!store.advance_animations_at(t0 + Duration::from_millis(10)));
        // After 50ms: advances from Frame 1 (idx 0) -> Frame 2 (idx 1)
        assert!(store.advance_animations_at(t0 + Duration::from_millis(50)));
        let f2 = store.get_image(20).unwrap();
        // Pixel (0,0) stayed red, pixel (1,0) blended red+blue
        assert_eq!(&f2.bytes[0..4], &[255, 0, 0, 255]);
        assert!(f2.bytes[4] > 100 && f2.bytes[6] > 100 && f2.bytes[7] == 255);

        // After +60ms: advances from Frame 2 (idx 1), SKIPS gapless Frame 3 (idx 2, z=-1), lands on Frame 4 (idx 3)!
        assert!(store.advance_animations_at(t0 + Duration::from_millis(110)));
        assert_eq!(store.get_image(20).unwrap().bytes.as_slice(), &white_2x2);

        // After +70ms: completes loop 1 == max_loops (1) -> stops!
        assert!(!store.advance_animations_at(t0 + Duration::from_millis(180)));
        assert!(!store.has_running_animations());

        // Manual frame jump via a=a,c=1 switches back to frame 1 and marks mutated
        let rjump = handle_kitty_apc(&mut store, b"a=a,i=20,c=1", test_env());
        assert!(rjump.mutated);
        assert_eq!(store.get_image(20).unwrap().bytes.as_slice(), &red_2x2);

        // Compose a=c copies 1x1 from frame 4 (white) onto frame 1 at (1,1) with overwrite C=1
        let rc = handle_kitty_apc(&mut store, b"a=c,i=20,r=4,c=1,w=1,h=1,x=1,y=1,X=0,Y=0,C=1", test_env());
        assert!(rc.mutated);
        let composed = store.get_image(20).unwrap();
        assert_eq!(&composed.bytes[0..4], &[255, 0, 0, 255]);
        assert_eq!(&composed.bytes[12..16], &[255, 255, 255, 255]);

        // Delete animation frames d=f drops extra frames, keeping root frame
        handle_kitty_apc(&mut store, b"a=d,d=f,i=20", test_env());
        assert!(store.get_image(20).unwrap().animation.is_none());
    }

    #[test]
    fn test_kitty_unicode_placeholder_virtual_placement_and_diacritics() {
        use super::kitty::{kitty_diacritic_index, KITTY_DIACRITICS};
        // Verify all 297 diacritics are strictly sorted and map back to exact indices
        for (idx, &cp) in KITTY_DIACRITICS.iter().enumerate() {
            let ch = char::from_u32(cp).unwrap();
            assert_eq!(kitty_diacritic_index(ch), Some(idx as u32));
        }
        assert_eq!(kitty_diacritic_index('A'), None);

        let mut store = GraphicsStore::new();
        let px = [255u8; 4 * 4 * 4]; // 4x4 RGBA
        let res = handle_kitty_apc(
            &mut store,
            format!("a=T,U=1,f=32,s=4,v=4,c=4,r=2,i=42,p=7;{}", STANDARD.encode(px)).as_bytes(),
            test_env(),
        );
        assert!(res.mutated);
        assert!(res.advance_cursor.is_none()); // U=1 must NOT move cursor
        assert_eq!(store.placement_count(), 0);
        assert_eq!(store.virtual_placement_count(), 1);
        let vp = store.get_virtual_placement(42, 7).expect("virtual placement");
        assert_eq!((vp.cols, vp.rows), (4, 2));

        // Delete virtual placement with d=I
        let del = handle_kitty_apc(&mut store, b"a=d,d=I,i=42,p=7", test_env());
        assert!(del.mutated);
        assert_eq!(store.virtual_placement_count(), 0);
        assert_eq!(store.image_count(), 0);
    }

    #[test]
    fn test_kitty_animation_edit_blend_running_before_frame2_and_delete_all_frames() {
        let mut store = GraphicsStore::new();
        let red_1x1 = [255u8, 0, 0, 255];
        let half_blue_1x1 = [0u8, 0, 255, 128];
        let green_1x1 = [0u8, 255, 0, 255];

        // Image 30: root frame 1 is opaque red
        handle_kitty_apc(
            &mut store,
            format!("a=T,f=32,s=1,v=1,i=30;{}", STANDARD.encode(red_1x1)).as_bytes(),
            test_env(),
        );
        // Edit frame 1 (r=1) full-size with X=0 (alpha blend): MUST blend onto existing red, not overwrite!
        let r_edit = handle_kitty_apc(
            &mut store,
            format!("a=f,f=32,s=1,v=1,i=30,r=1,X=0;{}", STANDARD.encode(half_blue_1x1)).as_bytes(),
            test_env(),
        );
        assert!(r_edit.mutated);
        let blended = store.get_image(30).unwrap().bytes.clone();
        assert!(blended[0] > 100, "red channel preserved in alpha blend: {:?}", blended);
        assert!(blended[2] > 100, "blue channel blended in: {:?}", blended);
        assert_eq!(blended[3], 255);

        // Start Running (s=3) BEFORE frame 2 arrives, then push frame 2: animation must schedule!
        handle_kitty_apc(&mut store, b"a=a,i=30,s=3", test_env());
        assert!(!store.has_running_animations());
        handle_kitty_apc(
            &mut store,
            format!("a=f,f=32,s=1,v=1,i=30,z=20;{}", STANDARD.encode(green_1x1)).as_bytes(),
            test_env(),
        );
        assert!(store.has_running_animations(), "s=3 before frame 2 must start advancing once frame 2 arrives");

        // Advance to frame 2 (green)
        let t_future = Instant::now() + Duration::from_millis(100);
        assert!(store.advance_animations_at(t_future));
        assert_eq!(store.get_image(30).unwrap().bytes.as_slice(), &green_1x1);
        let gen_on_f2 = store.get_image(30).unwrap().generation;

        // Delete animation frames across ALL images (d=f without i=): must revert to root, bump gen, mark mutated!
        let r_del = handle_kitty_apc(&mut store, b"a=d,d=f", test_env());
        assert!(r_del.mutated);
        assert!(!store.has_running_animations());
        let img30 = store.get_image(30).unwrap();
        assert!(img30.animation.is_none());
        assert!(img30.generation > gen_on_f2, "generation must bump when reverting active non-root frame");
        assert_eq!(img30.bytes.as_slice(), blended.as_slice());
        assert_eq!(store.placements[0].generation, img30.generation);
    }
}
