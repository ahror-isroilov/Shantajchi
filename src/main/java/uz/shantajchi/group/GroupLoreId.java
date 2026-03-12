package uz.shantajchi.group;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.*;
import java.io.Serializable;

@Embeddable
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @EqualsAndHashCode
public class GroupLoreId implements Serializable {

    @Column(name = "group_id")
    private Long groupId;

    @Column(name = "key")
    private String key;
}
