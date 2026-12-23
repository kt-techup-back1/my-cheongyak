import { areaText, areaUnitLabel, areaUnits, setAreaUnit, useAreaUnit } from '../lib/area';
import { UNKNOWN } from '../lib/format';

export function Area({ squareMeters }: { squareMeters: number | null | undefined }) {
  const unit = useAreaUnit();
  if (squareMeters == null || !(squareMeters > 0)) return UNKNOWN;
  return <span>{areaText(squareMeters, unit)}</span>;
}

export function AreaUnitSwitch() {
  const current = useAreaUnit();
  return (
    <div className="area-unit-switch" role="group" aria-label="면적 단위">
      {areaUnits.map((unit) => (
        <button
          key={unit}
          type="button"
          aria-pressed={unit === current}
          onClick={() => setAreaUnit(unit)}
        >
          {areaUnitLabel(unit)}
        </button>
      ))}
    </div>
  );
}
