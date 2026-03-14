package uz.shantajchi.bot;


import jakarta.persistence.*;
import lombok.*;
import uz.shantajchi.group.Group;

import java.time.OffsetDateTime;

import jakarta.persistence.*;
import lombok.*;
import uz.shantajchi.group.Group;

import java.time.OffsetDateTime;

@Entity
@Table(name = "member_profiles")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class MemberProfile {

    @EmbeddedId
    private MemberProfileId id;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("groupId")
    @JoinColumn(name = "group_id", referencedColumnName = "group_id")
    private Group group;

    @Column(name = "name")
    private String name;

    @Column(name = "traits", columnDefinition = "TEXT")
    private String traits;

    @Builder.Default
    @Column(name = "bot_attitude", nullable = false)
    private String botAttitude = "neutral";

    @Column(name = "speech_style", columnDefinition = "TEXT")
    private String speechStyle;

    @Column(name = "catchphrases", columnDefinition = "TEXT")
    private String catchphrases;

    @Column(name = "joke_patterns", columnDefinition = "TEXT")
    private String jokePatterns;

    @Builder.Default
    @Column(name = "last_updated", nullable = false)
    private OffsetDateTime lastUpdated = OffsetDateTime.now();

    @PreUpdate
    public void onUpdate() {
        lastUpdated = OffsetDateTime.now();
    }
}
