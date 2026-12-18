-- PHEE-482: the GovStack spec (7.1) defines 02 as a voucher and 04 as a proxy (virtual address). Payment Hub had
-- them the other way round. The code now follows the spec, so the codes already stored are swapped to keep their
-- meaning: a row stored as 02 was a virtual address, which is now 04, and a row stored as 04 was a voucher, now 02.
-- One statement per table, each swapping both codes at once.
UPDATE payment_modality_details
SET modality = CASE modality WHEN '02' THEN '04' ELSE '02' END
WHERE modality IN ('02', '04');

UPDATE error_tracking
SET modality = CASE modality WHEN '02' THEN '04' ELSE '02' END
WHERE modality IN ('02', '04');
