package uz.shantajchi.admin.media;


import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import uz.shantajchi.admin.auth.dto.AdminDtos;
import uz.shantajchi.media.MediaGroup;
import uz.shantajchi.media.MediaType;

/**
 * Media item management.
 * <p>
 * List + Add:   SUPER_ADMIN and OWNER (any authenticated user)
 * Update + Delete: SUPER_ADMIN only
 * <p>
 * All write operations go through MediaStore which keeps Redis cache consistent.
 */
@RestController
@RequestMapping("/api/admin/media")
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class AdminMediaController {

    private final AdminMediaService mediaService;

    @GetMapping
    public ResponseEntity<AdminDtos.PageDto<AdminDtos.MediaItemDto>> list(
            @RequestParam(required = false) MediaType type,
            @RequestParam(required = false) MediaGroup group,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(mediaService.list(type, group, active, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AdminDtos.MediaItemDto> getById(@PathVariable Long id) {
        return ResponseEntity.ok(mediaService.getById(id));
    }

    @PostMapping
    public ResponseEntity<AdminDtos.MediaItemDto> add(@Valid @RequestBody AdminDtos.CreateMediaRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(mediaService.add(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ResponseEntity<AdminDtos.MediaItemDto> update(
            @PathVariable Long id,
            @RequestBody AdminDtos.UpdateMediaRequest request) {
        return ResponseEntity.ok(mediaService.update(id, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ResponseEntity<Void> deactivate(@PathVariable Long id) {
        mediaService.deactivate(id);
        return ResponseEntity.noContent().build();
    }
}
