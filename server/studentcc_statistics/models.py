import math
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator


class Cohort(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)

    campus: Literal["CH", "VL", "AP", "BH"]
    semesterId: str = Field(min_length=1, max_length=80, pattern=r"^[A-Za-z0-9][A-Za-z0-9_-]*$")
    classId: str = Field(min_length=1, max_length=80, pattern=r"^[A-Za-z0-9][A-Za-z0-9_-]*$")
    stage: Literal["INTERNAL_60", "FINAL_100"]
    marksBasis: Literal[60, 100]

    @field_validator("marksBasis", mode="before")
    @classmethod
    def query_basis(cls, value):
        # URL query parameters arrive as text; only the two explicit supported bases are accepted.
        return int(value) if value in ("60", "100") else value

    @model_validator(mode="after")
    def matching_stage_and_basis(self):
        expected = 60 if self.stage == "INTERNAL_60" else 100
        if self.marksBasis != expected:
            raise ValueError("The assessment stage and total basis must match")
        return self


class Contribution(Cohort):
    courseCode: str = Field(min_length=1, max_length=32, pattern=r"^[A-Za-z0-9][A-Za-z0-9_()\-]*$")
    total: float = Field(ge=0, le=100, allow_inf_nan=False)

    @model_validator(mode="after")
    def within_assessment_basis(self):
        if self.total > self.marksBasis:
            raise ValueError("The contribution exceeds its assessment basis")
        return self

    @field_validator("total", mode="before")
    @classmethod
    def numeric_total(cls, value):
        if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
            raise ValueError("total must be a finite JSON number")
        return value


class Statistics(BaseModel):
    source: Literal["studentcc"] = "studentcc"
    campus: str
    semesterId: str
    classId: str
    stage: Literal["INTERNAL_60", "FINAL_100"] = "INTERNAL_60"
    marksBasis: Literal[60, 100] = 60
    count: int
    minContributors: int
    status: Literal["available", "insufficient_data"]
    updatedAt: str | None
    mean: float | None = None
    variance: float | None = None
    sd: float | None = None
    cgpaAtLeastNineCount: int = 0


class AcademicSummary(BaseModel):
    model_config = ConfigDict(extra="forbid")
    cgpaAtLeastNine: bool = Field(strict=True)
    # Single-field requests from older clients retain private-only consent.
    shareClassTally: bool = Field(default=False, strict=True)


class Withdrawal(BaseModel):
    source: Literal["studentcc"] = "studentcc"
    status: Literal["withdrawn"] = "withdrawn"
    deletedContributions: int
    deletedAcademicSummaries: int = 0
