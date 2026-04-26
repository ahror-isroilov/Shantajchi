package uz.zyrak.admin.media;


import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.dto.AdminDtos;
import uz.zyrak.media.*;

import java.util.List;
import java.util.NoSuchElementException;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminMediaService {

    private final MediaItemRepository mediaItemRepository;
    private final MediaStore mediaStore;


    @Transactional(readOnly = true)
    public AdminDtos.PageDto<AdminDtos.MediaItemDto> list(MediaType type, MediaGroup group,
                                                          Boolean active, int page, int size) {

        Page<MediaItem> result = fetchPage(type, group, active, page, size);

        return new AdminDtos.PageDto<>(
                result.getContent().stream().map(this::toDto).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public AdminDtos.MediaItemDto getById(Long id) {
        return toDto(requireItem(id));
    }

    @Transactional
    public AdminDtos.MediaItemDto add(AdminDtos.CreateMediaRequest req) {
        if (mediaItemRepository.existsByFileId(req.fileId())) {
            throw new IllegalStateException(
                    "A media item with fileId '" + req.fileId() + "' already exists.");
        }

        boolean added = mediaStore.add(req.type(), req.group(), req.fileId(), req.description());
        if (!added) {
            throw new IllegalStateException("Failed to add media item — duplicate fileId.");
        }

        MediaItem saved = mediaItemRepository.findByFileId(req.fileId())
                .orElseThrow(() -> new IllegalStateException("Media item not persisted: " + req.fileId()));

        log.info("[AdminMedia] Added {}:{} fileId={}", req.type(), req.group(), req.fileId());
        return toDto(saved);
    }

    @Transactional
    public AdminDtos.MediaItemDto update(Long id, AdminDtos.UpdateMediaRequest req) {
        MediaItem item = requireItem(id);

        MediaGroup oldGroup = item.getGrp();
        MediaType oldType = item.getType();

        boolean groupChanged = req.group() != null && !req.group().equals(oldGroup);

        if (req.group() != null) item.setGrp(req.group());
        if (req.description() != null) item.setDescription(req.description());

        mediaItemRepository.save(item);

        if (groupChanged) {
            mediaStore.invalidate(oldType, oldGroup);
            mediaStore.invalidate(item.getType(), item.getGrp());
        }

        log.info("[AdminMedia] Updated id={}", id);
        return toDto(item);
    }

    @Transactional
    public void deactivate(Long id) {
        MediaItem item = requireItem(id);
        boolean ok = mediaStore.deactivate(item.getFileId());
        if (!ok) {
            throw new NoSuchElementException("Media item not found: " + id);
        }
        log.info("[AdminMedia] Deactivated id={} fileId={}", id, item.getFileId());
    }

    private AdminDtos.MediaItemDto toDto(MediaItem m) {
        return new AdminDtos.MediaItemDto(
                m.getId(),
                m.getType(),
                m.getGrp(),
                m.getFileId(),
                m.getDescription(),
                m.isActive()
        );
    }


    private MediaItem requireItem(Long id) {
        return mediaItemRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Media item not found: " + id));
    }

    private Page<MediaItem> fetchPage(MediaType type, MediaGroup group,
                                      Boolean active, int page, int size) {
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "addedAt"));
        // Push all filtering into SQL — handles all filter combinations including nulls
        return mediaItemRepository.findFiltered(type, group, active, pageable);
    }
}