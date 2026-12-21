package com.zkw.badminton.dto;

import com.zkw.badminton.entity.Venue;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class NearbyVenueDTO {
    private Venue venue;
    private Double distanceMeters;
}
