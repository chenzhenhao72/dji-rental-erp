package com.dji.service;

import com.dji.repository.RegionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class RegionService {

    private final RegionRepository regionRepository;

    public List<Map<String, Object>> getProvinces(String keyword) {
        if (keyword != null && !keyword.isEmpty()) {
            return regionRepository.searchProvince(keyword);
        }
        return regionRepository.selectProvinces();
    }

    public List<Map<String, Object>> getCities(Integer provId, String keyword) {
        if (keyword != null && !keyword.isEmpty()) {
            return regionRepository.searchCity(provId, keyword);
        }
        return regionRepository.selectCitiesByProvId(provId);
    }

    public List<Map<String, Object>> getAreas(Integer cityId, String keyword) {
        if (keyword != null && !keyword.isEmpty()) {
            return regionRepository.searchArea(cityId, keyword);
        }
        return regionRepository.selectAreasByCityId(cityId);
    }
}
